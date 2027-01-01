/**
 * MediaX Audio Archive — Secure Server-Side Backend (Firebase Cloud Functions v2)
 *
 * Security invariants:
 * 1. GitHub token lives ONLY in Firebase Secret Manager (GITHUB_ARCHIVE_TOKEN).
 * 2. Every mutating endpoint verifies Firebase Auth ID Token (Bearer token).
 * 3. Every mutating endpoint requires explicit `userAuthorizedPublic === true`.
 * 4. Strict input validation, path confinement inside allowed archive directories,
 *    repo ownership checks, size limits, and zero credential logging.
 * 5. Central Firestore catalogue (`audio_archive_channels`, `audio_archive_tracks`)
 *    is written exclusively via Admin SDK.
 * 6. Per-uploader ownership: everyone signed in may upload new tracks and update
 *    their own tracks, but nobody can overwrite another user's uploaded track or
 *    GitHub asset (enforced via `ownerUid` claim + track owner check -> HTTP 403).
 */

const { onRequest } = require("firebase-functions/v2/https");
const { defineSecret } = require("firebase-functions/params");
const admin = require("firebase-admin");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");

const GITHUB_ARCHIVE_TOKEN = defineSecret("GITHUB_ARCHIVE_TOKEN");
const GITHUB_ARCHIVE_OWNER = defineSecret("GITHUB_ARCHIVE_OWNER");

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-mediax-34f634d7-0ed7-4ff7-9d2f-5d0cc1804aa9";

const MAX_UPLOAD_BYTES = 45 * 1024 * 1024; // Safe Contents API ceiling
const ALLOWED_PATH_PREFIXES = ["audio/", "thumbnails/", "metadata/", "index/"];
const ALLOWED_ROOT_FILES = new Set(["README.md"]);

const app = admin.apps.length ? admin.app() : admin.initializeApp();
const db = getFirestore(app, DATABASE_ID);

function sanitizeRepoName(raw) {
  if (typeof raw !== "string") return "";
  const cleaned = raw
    .trim()
    .replace(/[^a-zA-Z0-9._-]/g, "-")
    .replace(/-+/g, "-")
    .replace(/^[-.]+|[-.]+$/g, "")
    .slice(0, 100);
  if (!cleaned || !cleaned.startsWith("MediaX-")) return "";
  return cleaned;
}

function sanitizeId(raw, maxLen = 128) {
  if (typeof raw !== "string") return "";
  const cleaned = raw.trim().replace(/[^a-zA-Z0-9_-]/g, "");
  return cleaned.slice(0, maxLen);
}

function isValidRelativeArchivePath(relPath) {
  if (typeof relPath !== "string") return false;
  const trimmed = relPath.trim();
  if (!trimmed || trimmed.includes("..") || trimmed.startsWith("/") || trimmed.includes("\\")) {
    return false;
  }
  if (ALLOWED_ROOT_FILES.has(trimmed)) return true;
  if (!ALLOWED_PATH_PREFIXES.some((prefix) => trimmed.startsWith(prefix))) {
    return false;
  }
  return /^[a-zA-Z0-9_.\-\/]+$/.test(trimmed) && trimmed.length <= 200;
}

function extractVideoIdFromArchivePath(relPath) {
  const match = /^(?:audio|thumbnails|metadata)\/([a-zA-Z0-9_-]{1,64})\.[a-zA-Z0-9]{1,10}$/.exec(
    String(relPath || "").trim()
  );
  return match ? sanitizeId(match[1], 64) : "";
}

async function assertOrClaimTrackOwner(videoId, callerUid, repositoryName) {
  if (!videoId || !callerUid) return callerUid;
  const trackRef = db.collection("audio_archive_tracks").doc(videoId);
  const claimRef = db.collection("audio_archive_claims").doc(videoId);

  return db.runTransaction(async (tx) => {
    const [trackSnap, claimSnap] = await Promise.all([tx.get(trackRef), tx.get(claimRef)]);
    const existingOwner =
      (trackSnap.exists && typeof trackSnap.data()?.ownerUid === "string" && trackSnap.data().ownerUid) ||
      (claimSnap.exists && typeof claimSnap.data()?.ownerUid === "string" && claimSnap.data().ownerUid) ||
      "";

    if (existingOwner && existingOwner !== callerUid) {
      const err = new Error("Only the original uploader can modify or replace this track.");
      err.statusCode = 403;
      throw err;
    }

    if (!claimSnap.exists) {
      tx.set(claimRef, {
        videoId,
        ownerUid: callerUid,
        repositoryName: repositoryName || "",
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
    } else {
      tx.update(claimRef, {
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    return existingOwner || callerUid;
  });
}

function isValidHttpsUrl(raw) {
  if (typeof raw !== "string" || raw.length > 1024) return false;
  try {
    const parsed = new URL(raw);
    return parsed.protocol === "https:";
  } catch {
    return false;
  }
}

async function verifyBearerUser(req) {
  const header = req.headers.authorization || "";
  if (!header.startsWith("Bearer ")) {
    const err = new Error("Missing or invalid Authorization header.");
    err.statusCode = 401;
    throw err;
  }
  const token = header.slice("Bearer ".length).trim();
  if (!token) {
    const err = new Error("Empty bearer token.");
    err.statusCode = 401;
    throw err;
  }
  try {
    return await admin.auth().verifyIdToken(token);
  } catch {
    const err = new Error("Invalid or expired Firebase ID token.");
    err.statusCode = 401;
    throw err;
  }
}

async function githubFetch(path, token, options = {}) {
  const url = `https://api.github.com${path}`;
  const resp = await fetch(url, {
    ...options,
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: "application/vnd.github+json",
      "X-GitHub-Api-Version": "2022-11-28",
      "User-Agent": "MediaX-Audio-Archive-Backend/1.0",
      ...(options.headers || {}),
    },
  });
  return resp;
}

async function readExistingFileSha(owner, repo, relPath, token) {
  const resp = await githubFetch(
    `/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/contents/${relPath.split("/").map(encodeURIComponent).join("/")}`,
    token,
    { method: "GET" }
  );
  if (resp.status === 404) return { exists: false, sha: null, content: null };
  if (!resp.ok) {
    const text = await resp.text();
    const err = new Error(`GitHub GET contents failed (${resp.status}): ${text.slice(0, 180)}`);
    err.statusCode = resp.status;
    err.retryAfter = resp.headers.get("retry-after");
    throw err;
  }
  const json = await resp.json();
  const decoded = json.content
    ? Buffer.from(String(json.content).replace(/\s+/g, ""), "base64").toString("utf8")
    : null;
  return { exists: true, sha: json.sha || null, content: decoded };
}

async function putGitHubFile({ owner, repo, relPath, contentBase64, commitMessage, token, maxRetries = 3 }) {
  const encodedPath = relPath.split("/").map(encodeURIComponent).join("/");
  for (let attempt = 1; attempt <= maxRetries; attempt++) {
    const existing = await readExistingFileSha(owner, repo, relPath, token);
    const body = {
      message: commitMessage,
      content: contentBase64,
    };
    if (existing.sha) body.sha = existing.sha;

    const resp = await githubFetch(
      `/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/contents/${encodedPath}`,
      token,
      {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      }
    );

    if (resp.status === 409 && attempt < maxRetries) {
      await new Promise((r) => setTimeout(r, 300 * attempt));
      continue;
    }

    if (!resp.ok) {
      const text = await resp.text();
      const err = new Error(`GitHub PUT contents failed (${resp.status}): ${text.slice(0, 180)}`);
      err.statusCode = resp.status;
      err.retryAfter = resp.headers.get("retry-after");
      throw err;
    }
    const json = await resp.json();
    const branch = json.content?.url?.includes("ref=") ? "main" : "main";
    return {
      path: relPath,
      sha: json.content?.sha || "",
      rawUrl: `https://raw.githubusercontent.com/${owner}/${repo}/${branch}/${relPath}`,
    };
  }
  const err = new Error("Conflict updating GitHub file after retries.");
  err.statusCode = 409;
  throw err;
}

function sendError(res, err) {
  const code = Number(err.statusCode) || 500;
  if (err.retryAfter) {
    res.set("Retry-After", String(err.retryAfter));
  }
  res.status(code).json({
    error: err.message || "Internal archive backend error.",
  });
}

function buildReadme(channelName, channelId, createdIso, trackCount) {
  return [
    `# MediaX Audio Archive — ${channelName}`,
    "",
    `- **Channel Name:** ${channelName}`,
    `- **Channel ID:** \`${channelId}\``,
    "- **Archive Description:** Public audio archive indexed automatically by MediaX for authorized content.",
    `- **Archive Creation Date:** ${createdIso}`,
    `- **Archived Tracks:** ${trackCount}`,
    "- **Audio Format:** M4A (AAC-LC, 96 kbps default)",
    "",
    "## Directory Structure",
    "- `audio/` — Encoded M4A (AAC-LC) audio files",
    "- `thumbnails/` — Track thumbnails (JPG)",
    "- `metadata/` — Per-track Markdown metadata",
    "- `index/library.json` — Machine-readable archive catalogue",
    "",
  ].join("\n");
}

exports.archiveApi = onRequest(
  {
    region: "asia-southeast1",
    cors: false,
    timeoutSeconds: 180,
    memory: "512MiB",
    secrets: [GITHUB_ARCHIVE_TOKEN, GITHUB_ARCHIVE_OWNER],
  },
  async (req, res) => {
    try {
      const path = (req.path || "/").replace(/\/+$/, "") || "/";

      if (req.method === "GET" && path === "/health") {
        res.status(200).json({ ok: true, service: "mediax-audio-archive" });
        return;
      }

      if (req.method !== "POST") {
        res.status(405).json({ error: "Method not allowed." });
        return;
      }

      const caller = await verifyBearerUser(req);
      const callerUid = caller.uid;

      const token = GITHUB_ARCHIVE_TOKEN.value();
      const owner = GITHUB_ARCHIVE_OWNER.value();
      if (!token || !owner) {
        res.status(503).json({
          error: "Backend GitHub secrets are not configured yet (GITHUB_ARCHIVE_TOKEN / GITHUB_ARCHIVE_OWNER).",
        });
        return;
      }

      const body = req.body || {};
      if (body.userAuthorizedPublic !== true) {
        res.status(400).json({
          error: "Explicit user authorization for public repository upload is required.",
        });
        return;
      }

      if (path === "/ensureRepository") {
        const channelId = sanitizeId(body.channelId, 128);
        const channelName = String(body.channelName || "").trim().slice(0, 200);
        const suggested = sanitizeRepoName(body.suggestedRepoName);
        if (!channelId || !channelName || !suggested) {
          res.status(400).json({ error: "Invalid channelId, channelName, or suggestedRepoName." });
          return;
        }

        // Reuse existing channel repository from Firestore catalogue if present
        const chDoc = await db.collection("audio_archive_channels").doc(channelId).get();
        if (chDoc.exists) {
          const existingRepo = sanitizeRepoName(chDoc.data()?.repositoryName);
          if (existingRepo) {
            const checkResp = await githubFetch(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(existingRepo)}`, token);
            if (checkResp.ok) {
              const info = await checkResp.json();
              res.status(200).json({
                owner,
                repositoryName: info.name,
                repositoryUrl: info.html_url,
                defaultBranch: info.default_branch || "main",
                created: false,
              });
              return;
            }
          }
        }

        // Attempt to reuse suggested repo ONLY if tagged with this channelId; otherwise add collision suffix
        let targetRepo = suggested;
        const existingCheck = await githubFetch(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(targetRepo)}`, token);
        if (existingCheck.ok) {
          const info = await existingCheck.json();
          const desc = String(info.description || "");
          if (desc.includes(channelId)) {
            res.status(200).json({
              owner,
              repositoryName: info.name,
              repositoryUrl: info.html_url,
              defaultBranch: info.default_branch || "main",
              created: false,
            });
            return;
          }
          const suffix = channelId.slice(-6).replace(/[^a-zA-Z0-9]/g, "") || "id";
          targetRepo = `${suggested.slice(0, 90)}-${suffix}`;
        }

        // Check collision-suffixed repo or create new public repository
        const secondCheck = await githubFetch(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(targetRepo)}`, token);
        if (secondCheck.ok) {
          const info = await secondCheck.json();
          res.status(200).json({
            owner,
            repositoryName: info.name,
            repositoryUrl: info.html_url,
            defaultBranch: info.default_branch || "main",
            created: false,
          });
          return;
        }

        const createResp = await githubFetch("/user/repos", token, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            name: targetRepo,
            description: `MediaX Audio Archive for ${channelName} [channel:${channelId}]`,
            private: false,
            auto_init: true,
          }),
        });

        if (!createResp.ok && createResp.status !== 422) {
          const text = await createResp.text();
          const err = new Error(`GitHub repository creation failed (${createResp.status}): ${text.slice(0, 180)}`);
          err.statusCode = createResp.status;
          err.retryAfter = createResp.headers.get("retry-after");
          throw err;
        }

        const repoInfoResp = createResp.ok
          ? createResp
          : await githubFetch(`/repos/${encodeURIComponent(owner)}/${encodeURIComponent(targetRepo)}`, token);
        const repoInfo = await repoInfoResp.json();

        // Seed README.md safely
        const readme = buildReadme(channelName, channelId, new Date().toISOString(), 0);
        await putGitHubFile({
          owner,
          repo: repoInfo.name,
          relPath: "README.md",
          contentBase64: Buffer.from(readme, "utf8").toString("base64"),
          commitMessage: `Initialize MediaX Audio Archive for ${channelName}`,
          token,
        });

        await db.collection("audio_archive_channels").doc(channelId).set(
          {
            channelId,
            channelName,
            repositoryName: repoInfo.name,
            repositoryUrl: repoInfo.html_url,
            trackCount: 0,
            lastSyncedAt: FieldValue.serverTimestamp(),
            createdAt: FieldValue.serverTimestamp(),
            updatedAt: FieldValue.serverTimestamp(),
          },
          { merge: true }
        );

        res.status(200).json({
          owner,
          repositoryName: repoInfo.name,
          repositoryUrl: repoInfo.html_url,
          defaultBranch: repoInfo.default_branch || "main",
          created: true,
        });
        return;
      }

      if (path === "/uploadAsset") {
        const repoName = sanitizeRepoName(body.repositoryName);
        const relPath = String(body.relativePath || "").trim();
        const contentBase64 = String(body.contentBase64 || "");
        const commitMessage = String(body.commitMessage || "Update MediaX archive asset").slice(0, 140);

        if (!repoName || !isValidRelativeArchivePath(relPath) || !contentBase64) {
          res.status(400).json({ error: "Invalid repositoryName, relativePath, or contentBase64." });
          return;
        }
        const byteSize = Buffer.from(contentBase64, "base64").length;
        if (byteSize <= 0 || byteSize > MAX_UPLOAD_BYTES) {
          res.status(413).json({ error: "Asset size exceeds safe GitHub Contents API ceiling (45 MB)." });
          return;
        }

        // Prevent overwriting another user's uploaded track asset
        const assetVideoId = extractVideoIdFromArchivePath(relPath);
        if (assetVideoId) {
          await assertOrClaimTrackOwner(assetVideoId, callerUid, repoName);
        }

        const result = await putGitHubFile({
          owner,
          repo: repoName,
          relPath,
          contentBase64,
          commitMessage,
          token,
        });
        res.status(200).json(result);
        return;
      }

      if (path === "/updateIndex") {
        const repoName = sanitizeRepoName(body.repositoryName);
        const repoUrl = String(body.repositoryUrl || "");
        const channelId = sanitizeId(body.channelId, 128);
        const channelName = String(body.channelName || "").trim().slice(0, 200);
        const videoId = sanitizeId(body.videoId, 64);
        const title = String(body.title || "").trim().slice(0, 300);
        const originalUrl = String(body.originalUrl || "");
        const audioFile = String(body.audioFile || "");
        const audioUrl = String(body.audioUrl || "");
        const thumbnail = body.thumbnail ? String(body.thumbnail) : null;
        const thumbnailUrl = body.thumbnailUrl ? String(body.thumbnailUrl) : null;
        const metadataFile = String(body.metadataFile || "");
        const metadataUrl = String(body.metadataUrl || "");
        const durationSec = Math.max(0, Math.floor(Number(body.durationSec) || 0));
        const fileSizeBytes = Math.max(0, Math.floor(Number(body.fileSizeBytes) || 0));
        const format = String(body.format || "m4a").toLowerCase().slice(0, 12);
        const codec = String(body.codec || "AAC-LC").slice(0, 32);
        const bitrateKbps = Math.max(0, Math.floor(Number(body.bitrateKbps) || 96));
        const sha256Hash = String(body.sha256Hash || "").slice(0, 128);

        if (
          !repoName ||
          !isValidHttpsUrl(repoUrl) ||
          !channelId ||
          !channelName ||
          !videoId ||
          !title ||
          !isValidRelativeArchivePath(audioFile) ||
          !isValidHttpsUrl(audioUrl)
        ) {
          res.status(400).json({ error: "Invalid index payload fields." });
          return;
        }

        // Enforce per-uploader immutability before updating GitHub library.json or Firestore
        const effectiveOwnerUid = await assertOrClaimTrackOwner(videoId, callerUid, repoName);

        // Atomic merge of index/library.json
        const existingIndex = await readExistingFileSha(owner, repoName, "index/library.json", token);
        let parsed = { channel_id: channelId, channel_name: channelName, tracks: [] };
        if (existingIndex.content) {
          try {
            const obj = JSON.parse(existingIndex.content);
            if (obj && typeof obj === "object") parsed = obj;
          } catch {
            // Keep clean initialized index
          }
        }
        const byId = new Map();
        for (const t of Array.isArray(parsed.tracks) ? parsed.tracks : []) {
          if (t && typeof t.video_id === "string" && t.video_id) {
            byId.set(t.video_id, t);
          }
        }
        const entry = {
          video_id: videoId,
          title,
          audio_file: audioFile,
          metadata: metadataFile,
          duration: durationSec,
          format,
          bitrate: bitrateKbps,
          archive_status: "completed",
        };
        if (thumbnail) entry.thumbnail = thumbnail;
        byId.set(videoId, entry);

        const updatedIndexObj = {
          channel_id: channelId,
          channel_name: channelName,
          tracks: Array.from(byId.values()),
        };
        const indexRes = await putGitHubFile({
          owner,
          repo: repoName,
          relPath: "index/library.json",
          contentBase64: Buffer.from(JSON.stringify(updatedIndexObj, null, 2), "utf8").toString("base64"),
          commitMessage: `Update library.json index (${videoId})`,
          token,
        });

        const trackCount = updatedIndexObj.tracks.length;
        const readme = buildReadme(channelName, channelId, new Date().toISOString(), trackCount);
        await putGitHubFile({
          owner,
          repo: repoName,
          relPath: "README.md",
          contentBase64: Buffer.from(readme, "utf8").toString("base64"),
          commitMessage: `Update archive count (${trackCount})`,
          token,
        });

        // Update central Firestore catalogue via Admin SDK (write-protected from direct client SDK writes)
        const trackDocRef = db.collection("audio_archive_tracks").doc(videoId);
        const existingTrack = await trackDocRef.get();
        const trackPayload = {
          videoId,
          channelId,
          channelName,
          ownerUid: effectiveOwnerUid,
          title,
          originalUrl: isValidHttpsUrl(originalUrl) ? originalUrl : "",
          audioUrl,
          durationSec,
          fileSizeBytes,
          format,
          codec,
          bitrateKbps,
          sha256Hash,
          archiveStatus: "completed",
          updatedAt: FieldValue.serverTimestamp(),
        };
        if (thumbnailUrl && isValidHttpsUrl(thumbnailUrl)) trackPayload.thumbnailUrl = thumbnailUrl;
        if (metadataUrl && isValidHttpsUrl(metadataUrl)) trackPayload.metadataUrl = metadataUrl;
        if (!existingTrack.exists) trackPayload.createdAt = FieldValue.serverTimestamp();
        await trackDocRef.set(trackPayload, { merge: true });

        const chRef = db.collection("audio_archive_channels").doc(channelId);
        const existingCh = await chRef.get();
        const chPayload = {
          channelId,
          channelName,
          repositoryName: repoName,
          repositoryUrl: repoUrl,
          trackCount,
          lastSyncedAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        };
        if (!existingCh.exists) chPayload.createdAt = FieldValue.serverTimestamp();
        await chRef.set(chPayload, { merge: true });

        res.status(200).json({
          libraryJsonUrl: indexRes.rawUrl,
          trackCount,
        });
        return;
      }

      res.status(404).json({ error: `Unknown endpoint: ${path}` });
    } catch (err) {
      sendError(res, err);
    }
  }
);
