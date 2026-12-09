/**
 * Timed shares — temporarily share live location with someone who doesn't
 * have the app, via an expiring capability link.
 *
 * The link carries the decryption key in its URL FRAGMENT (never sent to any
 * server). The server stores only the ciphertext + expiry, so it can't read
 * the shared location.
 *
 *   POST /timed-share/create  (auth)   { payload, expiresAt }
 *     → creates a share doc, returns { shareId, expiresAt }
 *   POST /timed-share/read    (NO_AUTH) { shareId }
 *     → { payload, expiresAt } or 410 gone; lazy-purges expired docs
 *   POST /timed-share/stop    (auth)   { shareId }
 *     → sender deletes early
 *
 * Collection: timed_shares — docs { ownerUserId, payload, expiresAt }.
 * The payload is opaque ciphertext the server cannot decrypt.
 */

import { ok, fail, readBody } from "../lib/envelope.js";
import { createDocument, deleteDocument, listDocuments, Query, ownerPermissions, toDocId } from "../lib/appwrite.js";

const DB = "data_main";
const COL = "timed_shares";
const MAX_PAYLOAD = 100000; // ~100 KB of ciphertext per share

function randomShareId() {
  // ~128-bit random capability id
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

/** lazy cleanup: delete expired docs (a handful per call, cheap at this scale) */
async function purgeExpired(log) {
  try {
    const expired = await listDocuments(DB, COL, [
      Query.lessThan("expiresAt", new Date().toISOString()),
      Query.limit(10),
    ]);
    for (const d of expired?.json?.documents ?? []) {
      await deleteDocument(DB, COL, d.$id).catch(() => {});
      log(`purged expired share ${d.$id}`);
    }
  } catch (e) {
    log(`purge failed: ${e?.message}`);
  }
}

/** POST /timed-share/create */
export async function timedShareCreate({ req, res, log, user }) {
  const body = readBody(req);
  const payload = typeof body?.payload === "string" ? body.payload : "";
  const expiresAt = typeof body?.expiresAt === "string" ? body.expiresAt : "";
  if (!payload || payload.length > MAX_PAYLOAD) {
    return fail(res, 400, "validation_error", `payload must be 1..${MAX_PAYLOAD} chars`);
  }
  const expiry = new Date(expiresAt);
  if (isNaN(expiry.getTime()) || expiry.getTime() < Date.now() || expiry.getTime() > Date.now() + 7 * 24 * 3600 * 1000) {
    return fail(res, 400, "validation_error", "expiresAt must be a future time within 7 days");
  }

  purgeExpired(log);

  const shareId = randomShareId();
  const created = await createDocument(DB, COL, {
    documentId: toDocId(shareId),
    data: {
      ownerUserId: user.id,
      payload,
      expiresAt: expiry.toISOString(),
    },
    permissions: ownerPermissions(user.id),
  });
  if (!created.ok) {
    log(`create failed: ${created.status}`);
    return fail(res, 500, "general_error", "Failed to create share");
  }

  return ok(res, { shareId, expiresAt: expiry.toISOString() });
}

/** POST /timed-share/read — public; the share id is the capability */
export async function timedShareRead({ req, res, log }) {
  const body = readBody(req);
  const shareId = typeof body?.shareId === "string" ? body.shareId : "";
  if (!/^[0-9a-f]{32}$/.test(shareId)) {
    return fail(res, 400, "validation_error", "Invalid share id");
  }

  purgeExpired(log);

  const docs = await listDocuments(DB, COL, [Query.equal("$id", [toDocId(shareId)])]);
  const doc = docs?.json?.documents?.[0];
  if (!doc) {
    return fail(res, 410, "gone", "This share has expired or was stopped");
  }
  if (new Date(doc.expiresAt).getTime() < Date.now()) {
    await deleteDocument(DB, COL, doc.$id).catch(() => {});
    return fail(res, 410, "gone", "This share has expired");
  }

  return ok(res, { payload: doc.payload, expiresAt: doc.expiresAt });
}

/** POST /timed-share/stop — the sender stops early */
export async function timedShareStop({ req, res, log, user }) {
  const body = readBody(req);
  const shareId = typeof body?.shareId === "string" ? body.shareId : "";
  if (!/^[0-9a-f]{32}$/.test(shareId)) {
    return fail(res, 400, "validation_error", "Invalid share id");
  }

  const docs = await listDocuments(DB, COL, [Query.equal("$id", [toDocId(shareId)])]);
  const doc = docs?.json?.documents?.[0];
  if (!doc) return fail(res, 404, "not_found", "Share not found");
  if (doc.ownerUserId !== user.id) {
    return fail(res, 403, "forbidden", "Not your share");
  }

  await deleteDocument(DB, COL, doc.$id).catch(() => {});
  return ok(res, {});
}

/** PATCH /timed-share/payload — the sender pushes a fresh encrypted location */
export async function timedShareUpdate({ req, res, log, user }) {
  const body = readBody(req);
  const shareId = typeof body?.shareId === "string" ? body.shareId : "";
  const payload = typeof body?.payload === "string" ? body.payload : "";
  if (!/^[0-9a-f]{32}$/.test(shareId) || !payload || payload.length > MAX_PAYLOAD) {
    return fail(res, 400, "validation_error", "Invalid share id or payload");
  }

  const docs = await listDocuments(DB, COL, [Query.equal("$id", [toDocId(shareId)])]);
  const doc = docs?.json?.documents?.[0];
  if (!doc) return fail(res, 404, "not_found", "Share not found");
  if (doc.ownerUserId !== user.id) {
    return fail(res, 403, "forbidden", "Not your share");
  }

  const updated = await updateDocument(DB, COL, doc.$id, { payload });
  if (!updated.ok) {
    return fail(res, 500, "general_error", "Failed to update share");
  }
  return ok(res, {});
}
