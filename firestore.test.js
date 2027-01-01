const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write archive catalogue or jobs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("audio_archive_tracks").where("archiveStatus", "==", "completed").get());
  await assertFails(unauthDb.collection("audio_archive_channels").doc("UC123").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("archive_jobs").get());
});

test("Signed-in users can read completed archive tracks and channels, but cannot write catalogue directly", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("audio_archive_channels").doc("UC_TEST_1").set({
      channelId: "UC_TEST_1",
      channelName: "Example Music Channel",
      repositoryName: "MediaX-Example-Music-Channel",
      repositoryUrl: "https://github.com/example/MediaX-Example-Music-Channel",
      trackCount: 1,
      createdAt: new Date(Date.now() - 5000),
      updatedAt: new Date(Date.now() - 1000),
    });
    await db.collection("audio_archive_tracks").doc("dQw4w9WgXcQ").set({
      videoId: "dQw4w9WgXcQ",
      channelId: "UC_TEST_1",
      channelName: "Example Music Channel",
      title: "Sample Track",
      audioUrl: "https://raw.githubusercontent.com/example/MediaX-Example-Music-Channel/main/audio/dQw4w9WgXcQ.m4a",
      durationSec: 213,
      fileSizeBytes: 2560000,
      format: "m4a",
      archiveStatus: "completed",
      createdAt: new Date(Date.now() - 5000),
      updatedAt: new Date(Date.now() - 1000),
    });
    await db.collection("audio_archive_tracks").doc("draft_track").set({
      videoId: "draft_track",
      channelId: "UC_TEST_1",
      channelName: "Example Music Channel",
      title: "Pending Track",
      audioUrl: "https://raw.githubusercontent.com/example/MediaX-Example-Music-Channel/main/audio/draft_track.m4a",
      durationSec: 120,
      fileSizeBytes: 100000,
      format: "m4a",
      archiveStatus: "pending",
      createdAt: new Date(Date.now() - 5000),
      updatedAt: new Date(Date.now() - 1000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("audio_archive_channels").doc("UC_TEST_1").get());
  await assertSucceeds(aliceDb.collection("audio_archive_tracks").doc("dQw4w9WgXcQ").get());
  await assertSucceeds(aliceDb.collection("audio_archive_tracks").where("archiveStatus", "==", "completed").get());

  // Unfiltered query or pending doc must fail
  await assertFails(aliceDb.collection("audio_archive_tracks").get());
  await assertFails(aliceDb.collection("audio_archive_tracks").doc("draft_track").get());

  // Ordinary client writes to central catalogue must be rejected
  await assertFails(
    aliceDb.collection("audio_archive_tracks").doc("hijack").set({
      videoId: "hijack",
      channelId: "UC_TEST_1",
      channelName: "Hack",
      title: "Hack",
      audioUrl: "https://raw.githubusercontent.com/a/b/main/audio/hijack.m4a",
      durationSec: 10,
      fileSizeBytes: 100,
      format: "m4a",
      archiveStatus: "completed",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("User archive jobs enforce strict owner isolation, schema bounds, and immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_001").set({
      userId: ALICE_UID,
      videoId: "vid_001",
      channelId: "UC_CHAN_1",
      channelName: "Test Channel",
      title: "My Track",
      originalUrl: "https://www.youtube.com/watch?v=vid_001",
      state: "PENDING",
      qualityPreset: "EFFICIENT",
      publicAuthorized: true,
      createdAt: created,
      updatedAt: updated,
    })
  );

  // Partial update allowed for owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_001").update({
      state: "ENCODING",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot read or mutate Alice's job
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_001").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_001").update({
    state: "CANCELLED",
    updatedAt: new Date(Date.now() - 500),
  }));

  // Reject ghost fields and future timestamps
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_002").set({
      userId: ALICE_UID,
      videoId: "vid_002",
      channelId: "UC_CHAN_1",
      channelName: "Test Channel",
      title: "Extra",
      state: "PENDING",
      qualityPreset: "EFFICIENT",
      publicAuthorized: true,
      isAdmin: true,
      createdAt: created,
      updatedAt: updated,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_001").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("archive_jobs").doc("vid_001").update({
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});
