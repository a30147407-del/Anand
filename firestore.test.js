const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_parent_1";
const BOB_UID = "bob_parent_2";
const CHILD_ID = "child_pixel_7";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validChildPayload(uid) {
  const now = new Date();
  return {
    userId: uid,
    name: "Aarav",
    deviceModel: "Pixel 7a",
    pairingCode: "KG4829",
    isOnline: true,
    batteryLevel: 84,
    monitoringActive: true,
    contentFilterEnabled: true,
    blockAdult: true,
    blockGambling: true,
    blockViolence: true,
    blockSocial: false,
    dailyScreenLimitMinutes: 120,
    activeCheckInRequest: "none",
    createdAt: now,
    updatedAt: now,
  };
}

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

test("Unauthenticated user cannot read or write child devices", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("children").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("children").doc(CHILD_ID).set(validChildPayload(ALICE_UID))
  );
});

test("Owner can create and read child profile and subcollections", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const childRef = aliceDb.collection("users").doc(ALICE_UID).collection("children").doc(CHILD_ID);

  await assertSucceeds(childRef.set(validChildPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("children").get());

  await assertSucceeds(
    childRef.collection("notifications").doc("notif_1").set({
      userId: ALICE_UID,
      packageName: "com.whatsapp",
      appName: "WhatsApp",
      title: "New message",
      content: "Homework link",
      flaggedContent: false,
      capturedAtMillis: 1700000000000,
      syncedFromOffline: true,
      createdAt: new Date(),
    })
  );

  await assertSucceeds(
    childRef.collection("call_logs").doc("call_1").set({
      userId: ALICE_UID,
      phoneNumber: "+919876543210",
      contactName: "Mom",
      callType: "INCOMING",
      durationSeconds: 145,
      capturedAtMillis: 1700000010000,
      syncedFromOffline: true,
      createdAt: new Date(),
    })
  );

  await assertSucceeds(
    childRef.collection("checkins").doc("chk_1").set({
      userId: ALICE_UID,
      channel: "MIC",
      status: "CAPTURED",
      summary: "Ambient safety check-in (42 dB)",
      audioLevelDb: 42.5,
      capturedAtMillis: 1700000020000,
      createdAt: new Date(),
    })
  );
});

test("Cross-user access is strictly denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("children").doc(CHILD_ID).set(validChildPayload(ALICE_UID))
  );

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("children").doc(CHILD_ID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("children").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("children").doc(CHILD_ID).collection("notifications").get()
  );
});

test("Shadow update with ghost field and invalid enum fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const childRef = aliceDb.collection("users").doc(ALICE_UID).collection("children").doc(CHILD_ID);

  // Ghost field on create
  await assertFails(
    childRef.set({
      ...validChildPayload(ALICE_UID),
      isAdmin: true,
    })
  );

  await assertSucceeds(childRef.set(validChildPayload(ALICE_UID)));

  // Valid policy update
  await assertSucceeds(
    childRef.update({
      contentFilterEnabled: false,
      updatedAt: new Date(),
    })
  );

  // Invalid check-in request enum
  await assertFails(
    childRef.update({
      activeCheckInRequest: "covert",
      updatedAt: new Date(),
    })
  );

  // Orphaned subcollection write without existing child fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("children").doc("missing_child").collection("call_logs").doc("c1").set({
      userId: ALICE_UID,
      phoneNumber: "12345",
      contactName: "",
      callType: "MISSED",
      durationSeconds: 0,
      capturedAtMillis: 1700000000000,
      syncedFromOffline: false,
      createdAt: new Date(),
    })
  );
});
