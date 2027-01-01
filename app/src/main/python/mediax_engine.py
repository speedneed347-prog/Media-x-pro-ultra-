"""
MediaX Embedded CPython Downloader Engine (Chaquopy).

Executes genuine yt-dlp, yt-dlp-ejs, gallery-dl, streamlink, you-get,
QuickJS challenge runtime, and native FFmpeg/FFprobe binaries directly inside
Android's app-private sandbox with zero Termux dependency.

Security rules:
- Never disables TLS / certificate verification.
- Configures certifi CA bundle via SSL_CERT_FILE when available.
- Never fabricates PO tokens, cookies, or fake success statuses.
- Verifies real execution output (QuickJS expression result, FFmpeg null-mux
  smoke test, FFprobe version check, and yt_dlp.YoutubeDL instantiation).
"""

import importlib
import importlib.metadata
import json
import os
import re
import struct
import subprocess
import sys
import tempfile
import threading
import traceback

try:
    import certifi
    os.environ.setdefault("SSL_CERT_FILE", certifi.where())
except Exception:
    pass

_DIST_NAME_MAP = {
    "yt_dlp": "yt-dlp",
    "yt_dlp_ejs": "yt-dlp-ejs",
    "gallery_dl": "gallery-dl",
    "streamlink": "streamlink",
    "you_get": "you-get",
    "certifi": "certifi",
    "mutagen": "mutagen",
    "Cryptodome": "pycryptodomex",
    "urllib3": "urllib3",
    "websockets": "websockets",
}

_ELF_MACHINE_MAP = {
    3: "x86",
    40: "armeabi-v7a",
    62: "x86_64",
    183: "arm64-v8a",
}

_CANCEL_EVENT = threading.Event()
_DOWNLOAD_LOCK = threading.Lock()
_ACTIVE_DOWNLOAD_RUNNING = threading.Event()
_ACTIVE_PROCS_LOCK = threading.Lock()
_ACTIVE_PROCS = set()


def _kill_proc_after_grace(proc, grace_sec=0.5):
    try:
        proc.wait(timeout=grace_sec)
    except Exception:
        try:
            if proc.poll() is None:
                proc.kill()
        except Exception:
            pass


def request_cancel():
    """Signals cancellation to active yt-dlp download and immediately terminates active FFmpeg/subprocesses."""
    _CANCEL_EVENT.set()
    with _ACTIVE_PROCS_LOCK:
        procs = list(_ACTIVE_PROCS)
    for proc in procs:
        try:
            if proc.poll() is None:
                proc.terminate()
                threading.Thread(
                    target=_kill_proc_after_grace,
                    args=(proc, 0.5),
                    daemon=True,
                ).start()
        except Exception:
            pass


def is_download_active():
    """Returns True while a download or FFmpeg merge is currently running."""
    return _ACTIVE_DOWNLOAD_RUNNING.is_set()


def is_module_loaded(module_name):
    """Returns True if module_name is already imported in sys.modules."""
    return bool(module_name and module_name in sys.modules)


def reset_cancel():
    """Clears cancellation flag only when no prior download/merge is still winding down."""
    if _ACTIVE_DOWNLOAD_RUNNING.is_set():
        return False
    _CANCEL_EVENT.clear()
    return True


def _cleanup_partial_files(output_dir, safe_title, extra_paths=None):
    """Deletes partial/temp/intermediate stream artifacts matching safe_title after cancel."""
    removed = 0
    if extra_paths:
        for p in extra_paths:
            try:
                if p and os.path.isfile(p) and (
                    p.endswith(".part")
                    or p.endswith(".ytdl")
                    or p.endswith(".temp")
                    or p.endswith(".webp")
                    or ".temp." in os.path.basename(p).lower()
                    or re.search(r"\.f\d+\.(mp4|webm|m4a|mkv|mov|ogg|opus)$", p, re.IGNORECASE)
                ):
                    os.remove(p)
                    removed += 1
            except Exception:
                pass
    try:
        if not output_dir or not os.path.isdir(output_dir) or not safe_title:
            return removed
        for name in os.listdir(output_dir):
            if not name.startswith(safe_title):
                continue
            lower = name.lower()
            is_partial = (
                lower.endswith(".part")
                or lower.endswith(".ytdl")
                or lower.endswith(".temp")
                or lower.endswith(".webp")
                or lower.endswith(".jpg")
                or lower.endswith(".jpeg")
                or lower.endswith(".png")
                or ".part-frag" in lower
                or ".temp." in lower
                or re.search(r"\.f\d+\.(mp4|webm|m4a|mkv|mov|ogg|opus)$", lower)
            )
            if is_partial:
                full = os.path.join(output_dir, name)
                if os.path.isfile(full):
                    try:
                        os.remove(full)
                        removed += 1
                    except Exception:
                        pass
    except Exception:
        pass
    return removed


class _TrackedPopenScope:
    """Temporarily wraps subprocess.Popen while a download/merge is active so FFmpeg can be killed on cancel."""

    def __init__(self):
        self._orig_popen = None

    def __enter__(self):
        self._orig_popen = subprocess.Popen
        orig_popen = self._orig_popen

        class _TrackedPopen(orig_popen):
            def __init__(inner_self, *args, **kwargs):
                if _CANCEL_EVENT.is_set():
                    raise _DownloadCancelled("Download cancelled before starting subprocess")
                super().__init__(*args, **kwargs)
                with _ACTIVE_PROCS_LOCK:
                    _ACTIVE_PROCS.add(inner_self)

            def wait(inner_self, timeout=None):
                try:
                    return super().wait(timeout=timeout)
                finally:
                    if inner_self.poll() is not None:
                        with _ACTIVE_PROCS_LOCK:
                            _ACTIVE_PROCS.discard(inner_self)

            def communicate(inner_self, input=None, timeout=None):
                try:
                    return super().communicate(input=input, timeout=timeout)
                finally:
                    if inner_self.poll() is not None:
                        with _ACTIVE_PROCS_LOCK:
                            _ACTIVE_PROCS.discard(inner_self)

        subprocess.Popen = _TrackedPopen
        return self

    def __exit__(self, exc_type, exc_val, exc_tb):
        if self._orig_popen is not None:
            subprocess.Popen = self._orig_popen
        with _ACTIVE_PROCS_LOCK:
            _ACTIVE_PROCS.clear()
        return False


def _inspect_elf_arch(path):
    """Reads the ELF header machine field to verify native binary architecture."""
    try:
        with open(path, "rb") as fh:
            hdr = fh.read(20)
        if len(hdr) < 20 or hdr[:4] != b"\x7fELF":
            return None
        endian = "<" if hdr[5] == 1 else ">"
        e_machine = struct.unpack(endian + "H", hdr[18:20])[0]
        return _ELF_MACHINE_MAP.get(e_machine, f"elf-machine-{e_machine}")
    except Exception:
        return None


def _resolve_module_version(module_name, mod):
    ver = getattr(mod, "__version__", None)
    if module_name == "yt_dlp" and hasattr(mod, "version"):
        ver = getattr(mod.version, "__version__", ver)
    elif module_name == "yt_dlp_ejs":
        try:
            ver_mod = importlib.import_module("yt_dlp_ejs._version")
            ver = getattr(ver_mod, "__version__", None) or getattr(ver_mod, "version", ver)
        except Exception:
            pass
    elif module_name == "gallery_dl":
        try:
            ver_mod = importlib.import_module("gallery_dl.version")
            ver = getattr(ver_mod, "__version__", ver)
        except Exception:
            pass
    elif module_name == "streamlink":
        try:
            ver_mod = importlib.import_module("streamlink._version")
            ver = getattr(ver_mod, "__version__", ver)
        except Exception:
            pass
    elif module_name == "you_get" and not ver:
        try:
            ver_mod = importlib.import_module("you_get.version")
            ver = getattr(ver_mod, "__version__", ver)
        except Exception:
            pass
    elif module_name == "Cryptodome" and not ver:
        vinfo = getattr(mod, "version_info", None)
        if isinstance(vinfo, (tuple, list)):
            ver = ".".join(str(x) for x in vinfo)

    if not ver:
        dist_name = _DIST_NAME_MAP.get(module_name, module_name)
        try:
            ver = importlib.metadata.version(dist_name)
        except Exception:
            ver = None
    return str(ver) if ver else None


def _probe_import(module_name):
    try:
        mod = importlib.import_module(module_name)
        ver = _resolve_module_version(module_name, mod)
        extra = {}

        if module_name == "yt_dlp":
            # Verify YoutubeDL can actually be instantiated (not just an empty stub module)
            ydl_cls = getattr(mod, "YoutubeDL", None)
            if ydl_cls is None:
                return {"ok": False, "version": ver, "error": "yt_dlp.YoutubeDL class missing"}
            with ydl_cls({"quiet": True, "no_warnings": True, "skip_download": True}):
                pass
            if not ver:
                return {"ok": False, "version": None, "error": "yt_dlp version could not be determined"}

        if module_name == "yt_dlp_ejs":
            mod_dir = os.path.dirname(os.path.abspath(getattr(mod, "__file__", "") or ""))
            solver_core = os.path.join(mod_dir, "yt", "solver", "core.min.js")
            solver_lib = os.path.join(mod_dir, "yt", "solver", "lib.min.js")
            # Support zipped Chaquopy .imy resources via importlib.resources when disk path is inside archive
            has_assets = os.path.isfile(solver_core) and os.path.isfile(solver_lib)
            if not has_assets:
                try:
                    import importlib.resources as res
                    solver_pkg = res.files("yt_dlp_ejs.yt.solver")
                    core_ok = solver_pkg.joinpath("core.min.js").is_file()
                    lib_ok = solver_pkg.joinpath("lib.min.js").is_file()
                    has_assets = bool(core_ok and lib_ok)
                except Exception:
                    has_assets = False
            extra["solver_assets_ok"] = has_assets
            if not has_assets:
                return {
                    "ok": False,
                    "version": ver,
                    "error": "yt-dlp-ejs solver scripts (core.min.js / lib.min.js) missing",
                    "solver_assets_ok": False,
                }

        return {
            "ok": True,
            "version": str(ver or "installed"),
            "error": None,
            **extra,
        }
    except Exception as exc:
        return {"ok": False, "version": None, "error": f"{type(exc).__name__}: {exc}"}


def _build_env(ld_library_path=None):
    env = os.environ.copy()
    if ld_library_path:
        existing = env.get("LD_LIBRARY_PATH", "")
        parts = [p for p in (ld_library_path.split(":") + existing.split(":")) if p]
        seen = set()
        deduped = []
        for p in parts:
            if p not in seen:
                seen.add(p)
                deduped.append(p)
        env["LD_LIBRARY_PATH"] = ":".join(deduped)
    return env


def _probe_binary(binary_path, args, ld_library_path=None, expected_stdout=None, timeout_sec=8):
    if not binary_path:
        return {"ok": False, "version": None, "path": None, "error": "Binary path not provided"}
    if not os.path.exists(binary_path):
        return {"ok": False, "version": None, "path": binary_path, "error": "File does not exist"}
    if not os.access(binary_path, os.X_OK):
        return {"ok": False, "version": None, "path": binary_path, "error": "File is not executable (+x missing)"}
    arch = _inspect_elf_arch(binary_path)
    try:
        run_kwargs = {
            "stdout": subprocess.PIPE,
            "stderr": subprocess.PIPE,
            "timeout": timeout_sec,
            "check": False,
            "env": _build_env(ld_library_path),
        }
        # Android ART's libsigchain intercepts sigaction(SIGSEGV, SIG_DFL) when CPython's
        # _posixsubprocess resets signal handlers during fork_exec.
        if sys.platform == "android" or "ANDROID_ROOT" in os.environ:
            run_kwargs["restore_signals"] = False
        proc = subprocess.run([binary_path] + list(args), **run_kwargs)
        out = (proc.stdout or b"").decode("utf-8", errors="replace").strip()
        err = (proc.stderr or b"").decode("utf-8", errors="replace").strip()
        combined = (out or err).splitlines()
        first_line = combined[0][:160] if combined else f"exit={proc.returncode}"
        ok = proc.returncode == 0
        error_msg = None if ok else (err[:240] or out[:240] or f"exit={proc.returncode}")

        if ok and expected_stdout is not None and out != expected_stdout:
            ok = False
            error_msg = f"Unexpected output: expected '{expected_stdout}', got '{out[:80]}'"

        return {
            "ok": ok,
            "version": first_line,
            "path": binary_path,
            "arch": arch,
            "stdout": out[:200],
            "exit_code": proc.returncode,
            "error": error_msg,
        }
    except subprocess.TimeoutExpired:
        return {"ok": False, "version": None, "path": binary_path, "arch": arch, "error": f"Execution timed out after {timeout_sec}s"}
    except Exception as exc:
        return {"ok": False, "version": None, "path": binary_path, "arch": arch, "error": f"{type(exc).__name__}: {exc}"}


def _probe_ffmpeg_with_smoke(ffmpeg_path, ld_library_path=None):
    ver = _probe_binary(ffmpeg_path, ["-hide_banner", "-version"], ld_library_path)
    if not ver.get("ok"):
        ver["smoke_ok"] = False
        ver["smoke_detail"] = ver.get("error") or "version check failed"
        return ver

    # Harmless in-memory media-processing smoke test: generate 0.1s silence and discard via null muxer
    smoke = _probe_binary(
        ffmpeg_path,
        ["-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono", "-t", "0.1", "-f", "null", "-"],
        ld_library_path,
        timeout_sec=10,
    )
    ver["smoke_ok"] = bool(smoke.get("ok"))
    ver["smoke_detail"] = (
        "Null-mux audio processing test passed"
        if smoke.get("ok")
        else f"Media smoke test failed: {smoke.get('error')}"
    )
    if not smoke.get("ok"):
        ver["ok"] = False
        ver["error"] = ver["smoke_detail"]
    return ver


def _probe_quickjs(quickjs_path, ld_library_path=None):
    if not quickjs_path:
        return {"ok": False, "version": None, "path": None, "eval_ok": False, "error": "QuickJS binary path not provided"}
    qjs_res = _probe_binary(quickjs_path, ["-e", "print(1+1)"], ld_library_path, expected_stdout="2")
    if not qjs_res.get("ok") and os.path.exists(quickjs_path):
        alt = _probe_binary(quickjs_path, ["--eval", "print(1+1)"], ld_library_path, expected_stdout="2")
        if alt.get("ok"):
            qjs_res = alt
    qjs_res["eval_ok"] = bool(qjs_res.get("ok"))
    if qjs_res.get("ok"):
        qjs_res["version"] = f"eval(1+1)={qjs_res.get('stdout', '2')}"
    return qjs_res


def get_ytdlp_version():
    import yt_dlp
    return str(yt_dlp.version.__version__)


def probe_runtime(ffmpeg_path=None, ffprobe_path=None, quickjs_path=None, ld_library_path=None, skip_binary_probes=False):
    """
    Executes real Python imports, yt_dlp.YoutubeDL instantiation, and yt-dlp-ejs solver asset checks.
    When skip_binary_probes=True (Android Kotlin host), native binary probes run via Java ProcessBuilder
    to avoid CPython _posixsubprocess fork/sigaction collisions with Android ART libsigchain.
    """
    if skip_binary_probes:
        qjs_res = {"ok": False, "version": None, "path": quickjs_path, "eval_ok": False, "skipped": True}
        ffmpeg_res = {"ok": False, "version": None, "path": ffmpeg_path, "smoke_ok": False, "skipped": True}
        ffprobe_res = {"ok": False, "version": None, "path": ffprobe_path, "skipped": True}
    else:
        qjs_res = _probe_quickjs(quickjs_path, ld_library_path)
        ffmpeg_res = _probe_ffmpeg_with_smoke(ffmpeg_path, ld_library_path)
        ffprobe_res = _probe_binary(ffprobe_path, ["-hide_banner", "-version"], ld_library_path)

    result = {
        "python": {
            "ok": True,
            "version": sys.version.split()[0],
            "executable": sys.executable,
            "platform": sys.platform,
        },
        "packages": {
            "yt_dlp": _probe_import("yt_dlp"),
            "yt_dlp_ejs": _probe_import("yt_dlp_ejs"),
            "gallery_dl": _probe_import("gallery_dl"),
            "streamlink": _probe_import("streamlink"),
            "you_get": _probe_import("you_get"),
            "certifi": _probe_import("certifi"),
            "mutagen": _probe_import("mutagen"),
            "Cryptodome": _probe_import("Cryptodome"),
            "urllib3": _probe_import("urllib3"),
            "websockets": _probe_import("websockets"),
        },
        "binaries": {
            "ffmpeg": ffmpeg_res,
            "ffprobe": ffprobe_res,
            "quickjs": qjs_res,
        },
    }
    return json.dumps(result)


def register_external_engine_paths(paths_json):
    """Safely prepends verified pure-Python engine directories inside app-private storage to sys.path."""
    try:
        paths = json.loads(paths_json) if isinstance(paths_json, str) else list(paths_json or [])
        added = []
        for p in paths:
            if not p or not isinstance(p, str):
                continue
            real = os.path.realpath(p)
            if not os.path.isdir(real):
                continue
            # Keep only app-private mediax/engines paths to avoid arbitrary external imports
            if "/mediax/engines/" not in real.replace("\\", "/"):
                continue
            if real in sys.path:
                sys.path.remove(real)
            sys.path.insert(0, real)
            added.append(real)
        if added:
            importlib.invalidate_caches()
        return json.dumps({"ok": True, "added": added})
    except Exception as exc:
        return json.dumps({"ok": False, "added": [], "error": f"{type(exc).__name__}: {exc}"})


def verify_python_package(module_name):
    """Performs a real Python import and version check for an installed engine module."""
    info = _probe_import(module_name)
    return json.dumps(info)


def probe_gallery_dl(url):
    """Real gallery-dl extractor adapter: reports version and whether a URL is supported."""
    try:
        import gallery_dl
        from gallery_dl import extractor as gdl_extractor
        ver = _resolve_module_version("gallery_dl", gallery_dl) or "unknown"
        extr = gdl_extractor.find(url)
        if extr is None:
            return json.dumps({
                "ok": False,
                "engine": "gallery_dl",
                "version": ver,
                "supported": False,
                "error": "URL is not supported by gallery-dl extractors.",
            })
        return json.dumps({
            "ok": True,
            "engine": "gallery_dl",
            "version": ver,
            "supported": True,
            "category": getattr(extr, "category", "unknown"),
            "subcategory": getattr(extr, "subcategory", ""),
        })
    except Exception as exc:
        return json.dumps({
            "ok": False,
            "engine": "gallery_dl",
            "version": None,
            "supported": False,
            "error": f"{type(exc).__name__}: {exc}",
        })


def probe_streamlink(url):
    """Real Streamlink adapter: reports version and lists genuinely available streams."""
    try:
        import streamlink
        ver = _resolve_module_version("streamlink", streamlink) or "unknown"
        streams = streamlink.streams(url)
        if not streams:
            return json.dumps({
                "ok": False,
                "engine": "streamlink",
                "version": ver,
                "streams": [],
                "error": "No playable streams found by Streamlink for this URL.",
            })
        return json.dumps({
            "ok": True,
            "engine": "streamlink",
            "version": ver,
            "streams": sorted(list(streams.keys())),
        })
    except Exception as exc:
        return json.dumps({
            "ok": False,
            "engine": "streamlink",
            "version": None,
            "streams": [],
            "error": f"{type(exc).__name__}: {exc}",
        })


def probe_you_get(url):
    """Real you-get adapter: reports version and honest site resolution status."""
    try:
        import you_get
        from you_get import common as yg_common
        ver = _resolve_module_version("you_get", you_get) or "unknown"
        site, _ = yg_common.url_to_module(url)
        site_name = getattr(site, "__name__", None) or "unsupported"
        supported = site_name != "you_get.extractors.universal"
        return json.dumps({
            "ok": True,
            "engine": "you_get",
            "version": ver,
            "module": site_name,
            "supported": supported,
        })
    except Exception as exc:
        return json.dumps({
            "ok": False,
            "engine": "you_get",
            "version": None,
            "supported": False,
            "error": f"{type(exc).__name__}: {exc}",
        })


def _extract_http_status(msg):
    if not msg:
        return None
    m = re.search(r"HTTP Error\s+(\d{3})", msg, re.IGNORECASE)
    if m:
        return int(m.group(1))
    m2 = re.search(r"\b(403|404|410|429|500|502|503)\b", msg)
    if m2:
        return int(m2.group(1))
    return None


def _get_ytdlp_cache_dir(cache_dir=None):
    base = cache_dir if cache_dir else os.path.join(tempfile.gettempdir(), "ytdlp_cache")
    try:
        os.makedirs(base, exist_ok=True)
        return base
    except Exception:
        return False


def _is_youtube_url(url):
    lower = (url or "").lower()
    return (
        "youtube.com/" in lower
        or "youtu.be/" in lower
        or "youtube-nocookie.com/" in lower
    )


def _is_youtube_playlist_url(url):
    if not _is_youtube_url(url):
        return False
    try:
        from urllib.parse import urlparse, parse_qs
        parsed = urlparse(url or "")
        path = (parsed.path or "").lower()
        qs = parse_qs(parsed.query or "")
        list_vals = qs.get("list") or []
        return path.startswith("/playlist") or bool(list_vals and list_vals[0].strip())
    except Exception:
        lower = (url or "").lower()
        return "/playlist" in lower or "list=" in lower


def _is_pure_youtube_playlist_url(url):
    if not _is_youtube_url(url):
        return False
    try:
        from urllib.parse import urlparse
        parsed = urlparse(url or "")
        return (parsed.path or "").lower().startswith("/playlist")
    except Exception:
        return "/playlist" in (url or "").lower()


def _short_codec_name(codec):
    c = (codec or "").lower()
    if not c or c == "none":
        return ""
    if c.startswith("av01"):
        return "AV1"
    if c.startswith("vp09") or c.startswith("vp9"):
        return "VP9"
    if c.startswith("vp8"):
        return "VP8"
    if c.startswith("avc1") or c.startswith("h264"):
        return "H.264"
    if c.startswith("hev1") or c.startswith("hvc1") or c.startswith("h265"):
        return "HEVC"
    if c.startswith("mp4a"):
        return "AAC"
    if c.startswith("opus"):
        return "Opus"
    if c.startswith("vorbis"):
        return "Vorbis"
    if c.startswith("flac"):
        return "FLAC"
    if c.startswith("mp3"):
        return "MP3"
    return c.split(".")[0].upper()[:8]


def _base_ytdlp_opts(
    ffmpeg_path=None,
    quickjs_path=None,
    cookies_file=None,
    ld_library_path=None,
    cache_dir=None,
    include_js_runtime=True,
):
    if ld_library_path:
        merged_env = _build_env(ld_library_path)
        os.environ["LD_LIBRARY_PATH"] = merged_env.get("LD_LIBRARY_PATH", ld_library_path)
    opts = {
        "quiet": True,
        "no_warnings": True,
        "no_color": True,
        "nocheckcertificate": False,  # Always enforce TLS verification
        "socket_timeout": 20,
        "retries": 3,
        "fragment_retries": 3,
        "continuedl": True,
        "cachedir": _get_ytdlp_cache_dir(cache_dir),
    }
    if ffmpeg_path and os.path.exists(ffmpeg_path):
        opts["ffmpeg_location"] = ffmpeg_path
    if include_js_runtime and quickjs_path and os.path.exists(quickjs_path):
        opts["js_runtimes"] = {"quickjs": {"path": quickjs_path}}
    if cookies_file and os.path.exists(cookies_file) and os.path.getsize(cookies_file) > 0:
        opts["cookiefile"] = cookies_file
    return opts


def _build_format_label(fmt):
    height = fmt.get("height") or 0
    fps = fmt.get("fps")
    vcodec = fmt.get("vcodec") or "none"
    acodec = fmt.get("acodec") or "none"
    ext = (fmt.get("ext") or "mp4").upper()
    if vcodec == "none" and acodec != "none":
        abr = int(round(float(fmt.get("abr") or fmt.get("tbr") or 0)))
        ac_label = _short_codec_name(acodec)
        lang = (fmt.get("language") or "").strip()
        fid_lower = str(fmt.get("format_id") or "").lower()
        note_lower = str(fmt.get("format_note") or "").lower()
        drc = "DRC" if ("drc" in fid_lower or "drc" in note_lower) else ""
        parts = [p for p in [ext, ac_label if ac_label != ext else "", f"{abr}k" if abr > 0 else "", lang, drc] if p]
        return f"Audio Only ({' '.join(parts)})"
    tier = (
        "8K UHD" if height >= 4320 else
        "4K UHD" if height >= 2160 else
        "1440p QHD" if height >= 1440 else
        "1080p Full HD" if height >= 1080 else
        "720p HD" if height >= 720 else
        "480p SD" if height >= 480 else
        f"{height}p" if height > 0 else
        fmt.get("format_note") or "Original"
    )
    fps_suffix = f" {int(round(fps))}fps" if fps and fps > 35 else ""
    dyn_range = str(fmt.get("dynamic_range") or "").strip().upper()
    hdr_suffix = f" {dyn_range}" if dyn_range and dyn_range not in ("SDR", "UNKNOWN") else ""
    v_label = _short_codec_name(vcodec)
    codec_part = f" {v_label}" if v_label else ""
    merged = " + Audio" if (vcodec != "none" and acodec == "none") else ""
    return f"{tier}{fps_suffix}{hdr_suffix} ({ext}{codec_part}{merged})"


def _has_playable_formats(info):
    if not info:
        return False
    target = info
    if info.get("_type") == "playlist" and info.get("entries"):
        entries = [e for e in info.get("entries", []) if e]
        if not entries:
            return False
        target = entries[0]
    raw_formats = target.get("formats") or []
    return any(
        (f.get("url") or f.get("manifest_url")) and (
            (f.get("vcodec") and f.get("vcodec") != "none")
            or (f.get("acodec") and f.get("acodec") != "none")
        )
        for f in raw_formats
    )


def _count_video_formats_and_max_height(info):
    if not info:
        return 0, 0
    target = info
    if info.get("_type") == "playlist" and info.get("entries"):
        entries = [e for e in info.get("entries", []) if e]
        if not entries:
            return 0, 0
        target = entries[0]
    vids = [
        f for f in (target.get("formats") or [])
        if (f.get("url") or f.get("manifest_url"))
        and f.get("vcodec") and f.get("vcodec") != "none"
    ]
    max_h = max((int(f.get("height") or 0) for f in vids), default=0)
    return len(vids), max_h


def _extract_playlist_entries(
    yt_dlp,
    url,
    ffmpeg_path=None,
    quickjs_path=None,
    cookies_file=None,
    ld_library_path=None,
    cache_dir=None,
    playlist_max_items=0,
):
    opts = _base_ytdlp_opts(
        ffmpeg_path=ffmpeg_path,
        quickjs_path=quickjs_path,
        cookies_file=cookies_file,
        ld_library_path=ld_library_path,
        cache_dir=cache_dir,
        include_js_runtime=False,
    )
    opts["skip_download"] = True
    opts["extract_flat"] = "in_playlist"
    opts["noplaylist"] = False
    opts["lazy_playlist"] = False
    opts["ignoreerrors"] = True
    opts["socket_timeout"] = 10
    opts["retries"] = 1
    opts["extractor_retries"] = 1
    opts["fragment_retries"] = 0
    if playlist_max_items and int(playlist_max_items) > 0:
        opts["playlist_items"] = f"1-{int(playlist_max_items)}"
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    if not info:
        return None, []
    raw_entries = [e for e in (info.get("entries") or []) if e]
    entries = []
    for idx, entry in enumerate(raw_entries, start=1):
        title = (entry.get("title") or "").strip()
        if title in ("[Deleted video]", "[Private video]"):
            continue
        vid = str(entry.get("id") or "")
        entry_url = (entry.get("url") or "").strip()
        if not entry_url:
            if vid:
                entry_url = f"https://www.youtube.com/watch?v={vid}"
            else:
                continue
        elif not entry_url.startswith("http"):
            if vid:
                entry_url = f"https://www.youtube.com/watch?v={vid}"
            else:
                entry_url = f"https://www.youtube.com/watch?v={entry_url}"
        thumbs = entry.get("thumbnails") or []
        thumb_url = entry.get("thumbnail")
        if not thumb_url and thumbs:
            thumb_url = thumbs[-1].get("url")
        dur_sec = entry.get("duration")
        entries.append({
            "index": idx,
            "id": vid or str(idx),
            "title": title or f"Track {idx}",
            "url": entry_url,
            "duration_ms": int(float(dur_sec) * 1000) if dur_sec else None,
            "uploader": entry.get("uploader") or entry.get("channel") or "",
            "thumbnail_url": thumb_url,
        })
    return info, entries


def extract_media(
    url,
    ffmpeg_path=None,
    quickjs_path=None,
    cookies_file=None,
    ld_library_path=None,
    cache_dir=None,
    playlist_audio_enabled=False,
    playlist_max_items=0,
):
    """
    Runs real yt-dlp extraction returning ALL available video resolutions (144p to 8K)
    and ALL distinct audio formats. When playlist_audio_enabled=True and a YouTube playlist
    URL is supplied, also runs a fast flat playlist scan returning every track entry.
    """
    try:
        import yt_dlp
    except Exception as exc:
        return json.dumps({
            "ok": False,
            "stage": "Import yt_dlp",
            "extractor": "yt_dlp",
            "engine_version": "unavailable",
            "http_status": None,
            "error": f"Failed to import yt_dlp: {exc}",
        })

    engine_ver = str(yt_dlp.version.__version__)
    is_yt = _is_youtube_url(url)
    has_playlist_param = _is_youtube_playlist_url(url)
    is_pure_playlist = _is_pure_youtube_playlist_url(url)

    playlist_info = None
    playlist_entries = []
    if playlist_audio_enabled and has_playlist_param:
        try:
            playlist_info, playlist_entries = _extract_playlist_entries(
                yt_dlp=yt_dlp,
                url=url,
                ffmpeg_path=ffmpeg_path,
                quickjs_path=quickjs_path,
                cookies_file=cookies_file,
                ld_library_path=ld_library_path,
                cache_dir=cache_dir,
                playlist_max_items=playlist_max_items,
            )
        except Exception as exc:
            if is_pure_playlist:
                msg = str(exc)
                return json.dumps({
                    "ok": False,
                    "stage": "Playlist Extraction",
                    "extractor": "yt_dlp",
                    "engine_version": engine_ver,
                    "http_status": _extract_http_status(msg),
                    "error": msg[:600],
                })
            playlist_info = None
            playlist_entries = []

        if is_pure_playlist and playlist_entries:
            first_entry = playlist_entries[0]
            playlist_title = (playlist_info.get("title") if playlist_info else None) or "YouTube Playlist"
            return json.dumps({
                "ok": True,
                "source_url": url,
                "title": playlist_title,
                "site_name": (playlist_info.get("extractor_key") if playlist_info else None) or "YouTube Playlist",
                "extractor": (playlist_info.get("extractor") if playlist_info else None) or "youtube:tab",
                "engine_version": engine_ver,
                "description": f"{len(playlist_entries)} audio tracks ready to download.",
                "thumbnail_url": first_entry.get("thumbnail_url"),
                "duration_ms": None,
                "uploader": (playlist_info.get("uploader") or playlist_info.get("channel") or "") if playlist_info else "",
                "is_playlist": True,
                "playlist_count": len(playlist_entries),
                "playlist_title": playlist_title,
                "playlist_entries": playlist_entries,
                "has_playlist_param": True,
                "subtitles": [],
                "formats": [],
            })

    def _run_extract_attempt(use_android_vr_fallback=False):
        opts = _base_ytdlp_opts(
            ffmpeg_path=ffmpeg_path,
            quickjs_path=quickjs_path,
            cookies_file=None if use_android_vr_fallback else cookies_file,
            ld_library_path=ld_library_path,
            cache_dir=cache_dir,
            include_js_runtime=not use_android_vr_fallback,
        )
        opts["skip_download"] = True
        opts["extract_flat"] = False
        opts["noplaylist"] = True
        opts["lazy_playlist"] = True
        opts["playlist_items"] = "1"
        opts["check_formats"] = False
        opts["writesubtitles"] = False
        opts["writeautomaticsub"] = False
        opts["socket_timeout"] = 10 if use_android_vr_fallback else 20
        opts["retries"] = 1 if use_android_vr_fallback else 2
        opts["extractor_retries"] = 1 if use_android_vr_fallback else 2
        opts["fragment_retries"] = 0
        if is_yt:
            if use_android_vr_fallback:
                opts["extractor_args"] = {
                    "youtube": {
                        "player_client": ["android_vr"],
                        "skip": ["translated_subs"],
                    }
                }
            else:
                # Full default multi-client extraction (with QuickJS JS runtime)
                # returns ALL available resolutions (144p-8K, FPS, HDR, codecs, audio).
                opts["extractor_args"] = {
                    "youtube": {
                        "skip": ["translated_subs"],
                    }
                }
        with yt_dlp.YoutubeDL(opts) as ydl:
            return ydl.extract_info(url, download=False)

    try:
        info = None
        primary_exc = None
        try:
            full_info = _run_extract_attempt(use_android_vr_fallback=False)
            if _has_playable_formats(full_info):
                info = full_info
        except Exception as exc:
            primary_exc = exc
            info = None

        # On YouTube, fall back to android_vr if full extraction failed, OR supplement
        # if the primary response returned suspiciously few / low-res video streams.
        extra_raw_formats = []
        if is_yt:
            vid_count, max_h = _count_video_formats_and_max_height(info)
            if info is None or vid_count <= 2 or max_h <= 360:
                try:
                    vr_info = _run_extract_attempt(use_android_vr_fallback=True)
                    if info is None and _has_playable_formats(vr_info):
                        info = vr_info
                    elif info is not None and _has_playable_formats(vr_info):
                        vr_target = vr_info
                        if vr_info.get("_type") == "playlist" and vr_info.get("entries"):
                            vr_entries = [e for e in vr_info.get("entries", []) if e]
                            if vr_entries:
                                vr_target = vr_entries[0]
                        extra_raw_formats = vr_target.get("formats") or []
                except Exception:
                    pass

        if not info:
            if primary_exc is not None:
                raise primary_exc
            return json.dumps({
                "ok": False,
                "stage": "Metadata Extraction",
                "extractor": "yt_dlp",
                "engine_version": engine_ver,
                "http_status": None,
                "error": "yt-dlp returned empty metadata for this URL.",
            })

        is_playlist = (info.get("_type") == "playlist" and bool(info.get("entries"))) or bool(playlist_entries)
        playlist_count = len(playlist_entries)
        playlist_title = (playlist_info.get("title") if playlist_info else None)
        target = info
        if info.get("_type") == "playlist" and info.get("entries"):
            entries = [e for e in info.get("entries", []) if e]
            if not playlist_count:
                playlist_count = len(entries)
            if not entries:
                return json.dumps({
                    "ok": False,
                    "stage": "Playlist Extraction",
                    "extractor": info.get("extractor") or "yt_dlp",
                    "engine_version": engine_ver,
                    "http_status": None,
                    "error": "Playlist contains no accessible entries.",
                })
            target = entries[0]
            if not playlist_title:
                playlist_title = info.get("title")

        raw_formats = list(target.get("formats") or [])
        if extra_raw_formats:
            seen_fids = {str(rf.get("format_id") or "") for rf in raw_formats if rf.get("format_id")}
            for erf in extra_raw_formats:
                efid = str(erf.get("format_id") or "")
                if efid and efid not in seen_fids:
                    raw_formats.append(erf)
                    seen_fids.add(efid)

        has_ffmpeg = bool(ffmpeg_path and os.path.exists(ffmpeg_path))
        formatted = []
        seen_video_keys = set()

        video_only_or_muxed = [
            f for f in raw_formats
            if f.get("vcodec") and f.get("vcodec") != "none" and (f.get("url") or f.get("manifest_url"))
        ]
        video_only_or_muxed.sort(
            key=lambda f: (
                int(f.get("height") or 0),
                int(round(float(f.get("fps") or 0))),
                1 if str(f.get("dynamic_range") or "").upper() not in ("", "SDR", "UNKNOWN") else 0,
                1 if (f.get("acodec") and f.get("acodec") != "none") else 0,
                float(f.get("tbr") or 0),
            ),
            reverse=True,
        )

        # Preserve EVERY distinct resolution, FPS, HDR dynamic range, container, and codec without arbitrary caps.
        for f in video_only_or_muxed:
            h = int(f.get("height") or 0)
            w = int(f.get("width") or 0)
            fps_val = float(f["fps"]) if f.get("fps") else None
            fps_key = int(round(fps_val)) if fps_val else 0
            ext_key = (f.get("ext") or "mp4").lower()
            vcodec_short = _short_codec_name(f.get("vcodec"))
            hdr_key = str(f.get("dynamic_range") or "SDR").strip().upper()
            has_audio = bool(f.get("acodec") and f.get("acodec") != "none")
            needs_merge = (not has_audio) and has_ffmpeg
            dedup_key = (h, w, fps_key, hdr_key, ext_key, vcodec_short, has_audio, needs_merge)
            if dedup_key in seen_video_keys:
                continue
            seen_video_keys.add(dedup_key)

            fid = str(f.get("format_id") or "")
            selector = f"{fid}+bestaudio/best" if needs_merge else fid
            size_bytes = f.get("filesize") or f.get("filesize_approx")
            tbr = f.get("tbr")
            duration_sec = target.get("duration")
            if not size_bytes and tbr and duration_sec:
                size_bytes = int((float(tbr) * 1000.0 / 8.0) * float(duration_sec))

            formatted.append({
                "id": selector,
                "label": _build_format_label(f),
                "resolution": f"{w}×{h}" if (w > 0 and h > 0) else (f"{h}p" if h > 0 else "Auto"),
                "height_px": h,
                "width_px": w,
                "container": "MP4" if needs_merge else (f.get("ext") or "mp4").upper(),
                "codecs": f"{f.get('vcodec') or ''}/{f.get('acodec') or 'none'}",
                "bitrate_bps": int(float(tbr) * 1000.0) if tbr else None,
                "estimated_size_bytes": int(size_bytes) if size_bytes else None,
                "frame_rate": fps_val,
                "is_audio_only": False,
                "download_url": f.get("url") or f.get("manifest_url") or url,
                "protocol": f.get("protocol") or "https",
                "needs_merge": needs_merge,
                "source_tag": "yt-dlp + FFmpeg merge" if needs_merge else "yt-dlp direct",
            })

        audio_formats = [
            f for f in raw_formats
            if (not f.get("vcodec") or f.get("vcodec") == "none")
            and f.get("acodec") and f.get("acodec") != "none"
            and (f.get("url") or f.get("manifest_url"))
        ]
        audio_formats.sort(key=lambda f: float(f.get("abr") or f.get("tbr") or 0), reverse=True)
        seen_audio_keys = set()
        for af in audio_formats:
            abr_val = float(af.get("abr") or af.get("tbr") or 0)
            abr_bucket = int(round(abr_val / 16.0)) * 16
            a_ext = (af.get("ext") or "m4a").lower()
            a_codec = _short_codec_name(af.get("acodec"))
            a_lang = (af.get("language") or "").strip().lower()
            fid_lower = str(af.get("format_id") or "").lower()
            note_lower = str(af.get("format_note") or "").lower()
            a_drc = "drc" if ("drc" in fid_lower or "drc" in note_lower) else ""
            akey = (a_ext, a_codec, abr_bucket, a_lang, a_drc)
            if akey in seen_audio_keys:
                continue
            seen_audio_keys.add(akey)
            asize = af.get("filesize") or af.get("filesize_approx")
            duration_sec = target.get("duration")
            if not asize and abr_val > 0 and duration_sec:
                asize = int((abr_val * 1000.0 / 8.0) * float(duration_sec))
            formatted.append({
                "id": str(af.get("format_id") or "bestaudio"),
                "label": _build_format_label(af),
                "resolution": f"{int(round(abr_val))} kbps" if abr_val > 0 else "Audio Only",
                "height_px": -1,
                "width_px": 0,
                "container": (af.get("ext") or "m4a").upper(),
                "codecs": str(af.get("acodec") or "audio"),
                "bitrate_bps": int((abr_val if abr_val > 0 else 128) * 1000.0),
                "estimated_size_bytes": int(asize) if asize else None,
                "frame_rate": None,
                "is_audio_only": True,
                "download_url": af.get("url") or af.get("manifest_url") or url,
                "protocol": af.get("protocol") or "https",
                "needs_merge": False,
                "source_tag": "yt-dlp audio",
            })

        subs = list((target.get("subtitles") or {}).keys())[:10]
        duration_ms = int(float(target["duration"]) * 1000) if target.get("duration") else None

        return json.dumps({
            "ok": True,
            "source_url": url,
            "title": target.get("title") or info.get("title") or "Untitled Media",
            "site_name": target.get("extractor_key") or target.get("extractor") or "yt-dlp",
            "extractor": target.get("extractor") or info.get("extractor") or "yt-dlp",
            "engine_version": engine_ver,
            "description": (target.get("description") or "")[:300],
            "thumbnail_url": target.get("thumbnail"),
            "duration_ms": duration_ms,
            "uploader": target.get("uploader") or target.get("channel") or "",
            "channel_id": target.get("channel_id") or target.get("uploader_id") or "",
            "channel_name": target.get("channel") or target.get("uploader") or "",
            "video_id": target.get("id") or "",
            "is_playlist": is_playlist,
            "playlist_count": playlist_count,
            "playlist_title": playlist_title,
            "playlist_entries": playlist_entries,
            "has_playlist_param": has_playlist_param,
            "subtitles": subs,
            "formats": formatted,
        })
    except Exception as exc:
        msg = str(exc)
        return json.dumps({
            "ok": False,
            "stage": "Metadata Extraction",
            "extractor": "yt_dlp",
            "engine_version": engine_ver,
            "http_status": _extract_http_status(msg),
            "error": msg[:600],
            "traceback": traceback.format_exc()[-500:],
        })


class _DownloadCancelled(Exception):
    pass


def download_media(
    url,
    format_selector,
    output_dir,
    safe_title,
    ffmpeg_path=None,
    quickjs_path=None,
    cookies_file=None,
    progress_callback=None,
    ld_library_path=None,
    cache_dir=None,
    audio_format=None,
    audio_quality_kbps=0,
    embed_thumbnail=False,
    embed_metadata=False,
):
    """
    Executes a real yt-dlp download with resume support, FFmpeg audio+video merging,
    optional audio extraction/conversion (mp3/m4a/opus/flac/best) with metadata & cover art,
    immediate subprocess cancellation, partial-file cleanup, and live progress callbacks.
    """
    if not _DOWNLOAD_LOCK.acquire(blocking=False):
        return json.dumps({
            "ok": False,
            "stage": "Busy",
            "engine_version": "unknown",
            "http_status": None,
            "cancelled": False,
            "error": "Previous download or merge is still stopping. Please wait a moment and try again.",
        })

    _ACTIVE_DOWNLOAD_RUNNING.set()
    saved_paths = []
    engine_ver = "unknown"
    try:
        import yt_dlp
        engine_ver = str(yt_dlp.version.__version__)
        _CANCEL_EVENT.clear()
        os.makedirs(output_dir, exist_ok=True)

        def _hook(d):
            if _CANCEL_EVENT.is_set():
                raise _DownloadCancelled("Download cancelled by user")
            status = d.get("status")
            if status == "finished":
                fn = d.get("filename")
                if fn:
                    saved_paths.append(fn)
            if progress_callback is not None:
                try:
                    downloaded = int(d.get("downloaded_bytes") or 0)
                    total = int(d.get("total_bytes") or d.get("total_bytes_estimate") or 0)
                    speed = int(d.get("speed") or 0)
                    eta = int(d.get("eta") or -1)
                    progress_callback.onProgress(str(status or "downloading"), downloaded, total, speed, eta)
                except Exception:
                    pass

        def _pp_hook(d):
            if _CANCEL_EVENT.is_set():
                raise _DownloadCancelled("Download cancelled during post-processing")
            if d.get("status") == "finished":
                info_dict = d.get("info_dict") or {}
                fp = info_dict.get("filepath") or d.get("filename")
                if fp:
                    saved_paths.append(fp)

        has_ffmpeg = bool(ffmpeg_path and os.path.exists(ffmpeg_path))
        norm_audio_fmt = (audio_format or "").strip().lower()
        is_audio_extract = bool(norm_audio_fmt)

        opts = _base_ytdlp_opts(
            ffmpeg_path,
            quickjs_path,
            cookies_file,
            ld_library_path,
            cache_dir=cache_dir,
        )
        opts["format"] = format_selector or ("bestaudio/best" if is_audio_extract else "bestvideo+bestaudio/best")
        opts["outtmpl"] = os.path.join(output_dir, f"{safe_title}_%(id)s.%(ext)s")
        opts["progress_hooks"] = [_hook]
        opts["postprocessor_hooks"] = [_pp_hook]
        opts["noplaylist"] = True

        if is_audio_extract:
            postprocessors = []
            if has_ffmpeg and norm_audio_fmt != "best":
                postprocessors.append({
                    "key": "FFmpegExtractAudio",
                    "preferredcodec": norm_audio_fmt,
                    "preferredquality": str(int(audio_quality_kbps)) if audio_quality_kbps and int(audio_quality_kbps) > 0 else "0",
                })
            if has_ffmpeg and embed_metadata:
                postprocessors.append({
                    "key": "FFmpegMetadata",
                    "add_metadata": True,
                })
            if has_ffmpeg and embed_thumbnail and norm_audio_fmt in ("mp3", "m4a", "opus", "flac"):
                opts["writethumbnail"] = True
                postprocessors.append({
                    "key": "EmbedThumbnail",
                    "already_have_thumbnail": False,
                })
            if postprocessors:
                opts["postprocessors"] = postprocessors
        elif has_ffmpeg and "+" in (format_selector or ""):
            opts["merge_output_format"] = "mp4"

        with _TrackedPopenScope():
            with yt_dlp.YoutubeDL(opts) as ydl:
                info = ydl.extract_info(url, download=True)
                if _CANCEL_EVENT.is_set():
                    raise _DownloadCancelled("Download cancelled by user")
                final_path = None
                requested = info.get("requested_downloads") or []
                if requested and requested[0].get("filepath"):
                    final_path = requested[0]["filepath"]
                if (not final_path or not os.path.exists(final_path)) and saved_paths:
                    for candidate in reversed(saved_paths):
                        if candidate and os.path.exists(candidate) and not candidate.lower().endswith((".webp", ".jpg", ".jpeg", ".png", ".part", ".ytdl")):
                            final_path = candidate
                            break
                if (not final_path or not os.path.exists(final_path)) and norm_audio_fmt and norm_audio_fmt != "best":
                    base_guess = os.path.splitext(ydl.prepare_filename(info))[0]
                    alt = f"{base_guess}.{norm_audio_fmt}"
                    if os.path.exists(alt):
                        final_path = alt
                if not final_path:
                    final_path = ydl.prepare_filename(info)

                if not final_path or not os.path.exists(final_path) or os.path.getsize(final_path) <= 0:
                    return json.dumps({
                        "ok": False,
                        "stage": "Verify Saved Media",
                        "engine_version": engine_ver,
                        "http_status": None,
                        "error": f"Download finished but output file is missing or empty: {final_path}",
                    })

                final_ext = os.path.splitext(final_path)[1].lstrip(".").upper()
                return json.dumps({
                    "ok": True,
                    "file_path": final_path,
                    "size_bytes": os.path.getsize(final_path),
                    "engine_version": engine_ver,
                    "extractor": info.get("extractor") or "yt-dlp",
                    "container": final_ext or (norm_audio_fmt.upper() if norm_audio_fmt else ""),
                })
    except _DownloadCancelled:
        _cleanup_partial_files(output_dir, safe_title, saved_paths)
        return json.dumps({
            "ok": False,
            "stage": "Cancelled",
            "engine_version": engine_ver,
            "http_status": None,
            "cancelled": True,
            "error": "Download cancelled by user.",
        })
    except Exception as exc:
        msg = str(exc)
        if _CANCEL_EVENT.is_set():
            _cleanup_partial_files(output_dir, safe_title, saved_paths)
            return json.dumps({
                "ok": False,
                "stage": "Cancelled",
                "engine_version": engine_ver,
                "http_status": None,
                "cancelled": True,
                "error": "Download cancelled by user.",
            })
        return json.dumps({
            "ok": False,
            "stage": "Media Download",
            "engine_version": engine_ver,
            "http_status": _extract_http_status(msg),
            "error": msg[:600],
        })
    finally:
        if _CANCEL_EVENT.is_set():
            _cleanup_partial_files(output_dir, safe_title, saved_paths)
        _ACTIVE_DOWNLOAD_RUNNING.clear()
        _DOWNLOAD_LOCK.release()
