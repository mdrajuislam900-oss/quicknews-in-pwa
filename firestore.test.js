const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_raju";
const ADMIN_EMAIL = "mdrajuislam900@gmail.com";
const READER_UID = "reader_123";
const OTHER_UID = "reader_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

function adminContext() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  });
}

function unverifiedAdminSpoofContext() {
  return testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  });
}

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("site_config").doc("ads_settings").get());
  await assertFails(unauthDb.collection("analytics_daily").get());
  await assertFails(unauthDb.collection("story_stats").get());
  await assertFails(unauthDb.collection("users").doc(READER_UID).collection("bookmarks").get());
});

test("Verified admin can create and partially update site_config/ads_settings", async () => {
  const db = adminContext().firestore();
  const past = new Date(Date.now() - 5000);
  const docRef = db.collection("site_config").doc("ads_settings");

  await assertSucceeds(
    docRef.set({
      adsEnabled: false,
      adsenseClientId: "",
      updatedBy: ADMIN_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    docRef.update({
      adsEnabled: true,
      adsenseClientId: "ca-pub-1234567890123456",
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field shadow update
  await assertFails(
    docRef.update({
      adsEnabled: false,
      extraFlag: true,
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    docRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Unverified spoofed email cannot access admin collections", async () => {
  const db = unverifiedAdminSpoofContext().firestore();
  const past = new Date(Date.now() - 5000);
  await assertFails(db.collection("site_config").doc("ads_settings").get());
  await assertFails(
    db.collection("site_config").doc("ads_settings").set({
      adsEnabled: true,
      adsenseClientId: "ca-pub-evil",
      updatedBy: "spoof_uid",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertFails(db.collection("analytics_daily").get());
  await assertFails(db.collection("story_stats").get());
});

test("Non-admin signed-in reader cannot read or mutate analytics or ad settings", async () => {
  const db = testEnv.authenticatedContext(READER_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  await assertFails(db.collection("site_config").doc("ads_settings").get());
  await assertFails(db.collection("analytics_daily").get());
  await assertFails(db.collection("story_stats").get());
});

test("Verified admin can create, update, and list daily analytics and story stats", async () => {
  const db = adminContext().firestore();
  const past = new Date(Date.now() - 5000);
  const dateId = "2026-12-30";

  await assertSucceeds(
    db.collection("analytics_daily").doc(dateId).set({
      dateKey: dateId,
      totalViews: 120,
      todayVisits: 45,
      topNewsViews: 40,
      wbViews: 25,
      jobsViews: 20,
      indiaViews: 22,
      globalViews: 13,
      updatedBy: ADMIN_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    db.collection("analytics_daily").doc(dateId).update({
      totalViews: 125,
      todayVisits: 46,
      topNewsViews: 43,
      wbViews: 26,
      jobsViews: 20,
      indiaViews: 23,
      globalViews: 13,
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(db.collection("analytics_daily").get());

  // Reject future timestamp
  await assertFails(
    db.collection("analytics_daily").doc("2026-12-31").set({
      dateKey: "2026-12-31",
      totalViews: 1,
      todayVisits: 1,
      topNewsViews: 1,
      wbViews: 0,
      jobsViews: 0,
      indiaViews: 0,
      globalViews: 0,
      updatedBy: ADMIN_UID,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Story stats
  await assertSucceeds(
    db.collection("story_stats").doc("story_abc123").set({
      storyKey: "story_abc123",
      title: "Kolkata Metro East-West corridor crosses record ridership",
      category: "WB",
      source: "QuickNews Desk",
      views: 15,
      shares: 4,
      updatedBy: ADMIN_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject invalid category enum
  await assertFails(
    db.collection("story_stats").doc("story_bad").set({
      storyKey: "story_bad",
      title: "Bad category test",
      category: "SPORTS",
      source: "Test",
      views: 1,
      shares: 0,
      updatedBy: ADMIN_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(db.collection("story_stats").orderBy("views", "desc").limit(10).get());
});

test("User bookmarks are strictly isolated to the owner", async () => {
  const readerDb = testEnv.authenticatedContext(READER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const past = new Date(Date.now() - 5000);

  const bookmarkRef = readerDb
    .collection("users")
    .doc(READER_UID)
    .collection("bookmarks")
    .doc("story_1");

  await assertSucceeds(
    bookmarkRef.set({
      userId: READER_UID,
      storyKey: "story_1",
      title: "India GDP growth forecast raised for FY27",
      category: "INDIA",
      url: "https://example.com/story-1",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    readerDb.collection("users").doc(READER_UID).collection("bookmarks").get()
  );

  await assertFails(
    otherDb.collection("users").doc(READER_UID).collection("bookmarks").doc("story_1").get()
  );
  await assertFails(
    otherDb.collection("users").doc(READER_UID).collection("bookmarks").get()
  );
});
