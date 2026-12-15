// Security-rules tests. Run with `npm test` (starts the emulators via the Firebase CLI).
// Each block pairs what must be denied with the legitimate use that must still work.
// Covers what the current rules enforce; the stricter per-site checks they don't yet
// make are left for the rules-hardening work.

import { readFileSync } from "node:fs";
import { after, before, beforeEach, describe, test } from "node:test";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from "@firebase/rules-unit-testing";
import { doc, getDoc, setDoc, updateDoc } from "firebase/firestore";
import { ref, set, get } from "firebase/database";
import { ref as sref, getBytes, uploadString } from "firebase/storage";

const root = new URL("../", import.meta.url);
const read = (f) => readFileSync(new URL(f, root), "utf8");

let env;

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-bevest",
    firestore: { rules: read("firestore.rules") },
    database: { rules: read("database.rules.json") },
    storage: { rules: read("storage.rules") },
  });
});

after(async () => env?.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.clearDatabase();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const user = (role, extra = {}) => ({ role, active: true, email: `${role}@x.test`, ...extra });
    await setDoc(doc(db, "users/admin1"), user("ADMIN"));
    await setDoc(doc(db, "users/c1"), user("CONTRACTOR", { contractorId: "c1" }));
    await setDoc(doc(db, "users/c2"), user("CONTRACTOR"));
    await setDoc(doc(db, "users/sso1"), user("SSO", { contractorId: "c1", siteId: "SITE-A" }));
    await setDoc(doc(db, "users/sso2"), user("SSO", { contractorId: "c2", siteId: "SITE-B" }));
    await setDoc(doc(db, "workers/W1"), { siteId: "SITE-A", contractorId: "c1", active: true });
    await setDoc(doc(db, "workers/W2"), { siteId: "SITE-B", contractorId: "c2", active: true });
    await setDoc(doc(db, "vests/V1"), { assignedWorkerId: "W2", status: "ASSIGNED" });
    await setDoc(doc(db, "vests/V2"), { assignedWorkerId: null, status: "AVAILABLE" });
    await setDoc(doc(db, "projects/P2"), { contractorId: "c2", name: "Site B" });
    await setDoc(doc(db, "alerts/AL-A"), { siteId: "SITE-A", contractorId: "c1", status: "ACTIVE", type: "FALL_DETECTED" });
    await setDoc(doc(db, "incidents/IN-A"), { siteId: "SITE-A", contractorId: "c1", outcome: null });

    await set(ref(ctx.database(), "liveReadings/W1"), { vestId: "V9", timestamp: 1, heartRate: 80, safetyResponse: "NONE" });
    await uploadString(sref(ctx.storage(), "reports/c1/2026-10.pdf"), "pdf");
    await uploadString(sref(ctx.storage(), "reports/c2/2026-10.pdf"), "pdf");
  });
});

const as = (uid, claims = {}) => env.authenticatedContext(uid, claims);
const fs = (uid, claims) => as(uid, claims).firestore();

describe("worker ID counter", () => {
  test("only ever moves forward", async () => {
    await assertSucceeds(setDoc(doc(fs("sso1"), "counters/workers"), { last: 5 }));
    await assertFails(setDoc(doc(fs("sso1"), "counters/workers"), { last: 3 }));
    await assertSucceeds(setDoc(doc(fs("sso2"), "counters/workers"), { last: 6 }));
  });
});

describe("shifts", () => {
  const shift = (site, contractorId, startedBy) => ({
    siteId: site, contractorId, date: "2026-10-29", startedBy, startedByName: "x",
    workerCount: 2, readyCount: 1, issues: ["W1: No vest paired"],
  });

  test("an SSO watches and starts today's shift only on their own site", async () => {
    await assertSucceeds(getDoc(doc(fs("sso1"), "shifts/SITE-A_2026-10-29")));
    await assertFails(getDoc(doc(fs("sso1"), "shifts/SITE-B_2026-10-29")));
    await assertFails(setDoc(doc(fs("sso1"), "shifts/SITE-B_2026-10-29"), shift("SITE-B", "c2", "sso1")));
    await assertSucceeds(setDoc(doc(fs("sso1"), "shifts/SITE-A_2026-10-29"), shift("SITE-A", "c1", "sso1")));
  });

  test("a recheck can't rewrite who started the shift; the contractor can read it", async () => {
    await assertSucceeds(setDoc(doc(fs("sso1"), "shifts/SITE-A_2026-10-29"), shift("SITE-A", "c1", "sso1")));
    await assertFails(updateDoc(doc(fs("sso1"), "shifts/SITE-A_2026-10-29"), { startedBy: "someone" }));
    await assertSucceeds(updateDoc(doc(fs("sso1"), "shifts/SITE-A_2026-10-29"), { readyCount: 2, issues: [], checkedBy: "sso1" }));
    await assertSucceeds(getDoc(doc(fs("c1"), "shifts/SITE-A_2026-10-29")));
    await assertFails(getDoc(doc(fs("c2"), "shifts/SITE-A_2026-10-29")));
  });
});

describe("alerts: responding", () => {
  test("an SSO marks an alert as theirs with their name", async () => {
    await assertSucceeds(updateDoc(doc(fs("sso1"), "alerts/AL-A"), {
      status: "ACKNOWLEDGED", acknowledgedBy: "sso1", acknowledgedByName: "Officer One",
    }));
  });
});

describe("live readings (Realtime Database)", () => {
  const rtdb = (uid, claims) => as(uid, claims).database();

  test("the vest firmware writes real readings", async () => {
    await assertSucceeds(set(ref(rtdb("vest-device", { device: true }), "liveReadings/W1"), { timestamp: 3, simulated: false }));
  });

  test("anyone signed in reads live data, nobody signed out does", async () => {
    await assertSucceeds(get(ref(rtdb("c2", { role: "CONTRACTOR" }), "liveReadings/W1")));
    await assertFails(get(ref(env.unauthenticatedContext().database(), "liveReadings/W1")));
  });
});

describe("report PDFs (Storage)", () => {
  test("a contractor reads only their own reports", async () => {
    await assertFails(getBytes(sref(as("c1").storage(), "reports/c2/2026-10.pdf")));
    await assertSucceeds(getBytes(sref(as("c1").storage(), "reports/c1/2026-10.pdf")));
    await assertSucceeds(getBytes(sref(as("admin1").storage(), "reports/c2/2026-10.pdf")));
  });
});
