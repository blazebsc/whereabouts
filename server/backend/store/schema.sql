-- Whereabouts Server schema
-- Port of provision.mjs + users (standalone) + group key tables (recovered
-- from keyRotation.js; they were absent from provision.mjs).

-- All CREATE TABLEs first, then all indexes; executed per-statement.

CREATE TABLE IF NOT EXISTS "user_keys" (
  "ownerUserId" TEXT NOT NULL,
  "encryptedSymmetricKey" TEXT NOT NULL,
  "encryptedPrivateKey" TEXT NOT NULL,
  "encryptedPublicKey" TEXT NOT NULL,
  "publicKey" TEXT NOT NULL,
  "oldMasterKeys" TEXT,
  "loginSalt" TEXT NOT NULL,
  "dataSalt" TEXT,
  "loginAlg" TEXT NOT NULL,
  "dataAlg" TEXT NOT NULL,
  "schemeVersion" TEXT,
  "userKeyVersion" INTEGER NOT NULL,
  "encryptedContactEmail" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "timed_shares" (
  "ownerUserId" TEXT NOT NULL,
  "payload" TEXT NOT NULL,
  "expiresAt" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "plans" (
  "planType" TEXT NOT NULL,
  "billingPeriod" TEXT NOT NULL,
  "groupId" TEXT,
  "ownerUserId" TEXT,
  "expiresAt" TEXT,
  "cancelledAt" TEXT,
  "groupsLimitOverride" INTEGER,
  "provider" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "devices" (
  "ownerUserId" TEXT NOT NULL,
  "deviceId" TEXT NOT NULL,
  "sessionId" TEXT NOT NULL,
  "deviceType" TEXT NOT NULL,
  "pushProvider" TEXT NOT NULL,
  "pushToken" TEXT,
  "locationPushToken" TEXT,
  "pushProviderConfig" TEXT,
  "pushTargetId" TEXT,
  "deviceData" TEXT,
  "encryptedSenderKey" TEXT,
  "userKeyVersion" INTEGER,
  "batteryAlertSettings" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "groups" (
  "ownerUserId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "resourceData" TEXT NOT NULL,
  "serverIntegrity" TEXT NOT NULL,
  "schemeVersion" TEXT NOT NULL,
  "planType" TEXT NOT NULL,
  "fallbackPlanType" TEXT NOT NULL,
  "planExpiresAt" TEXT,
  "provider" TEXT,
  "groupPlans" TEXT,
  "imagePath" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_members" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "verification" TEXT NOT NULL,
  "resourceData" TEXT NOT NULL,
  "paralinoId" TEXT,
  "locationIds" TEXT,
  "imagePath" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_settings" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "memberIntegrity" TEXT NOT NULL,
  "groupIntegrity" TEXT,
  "memberIntegrityUserKeyVersion" INTEGER NOT NULL,
  "groupIntegrityUserKeyVersion" INTEGER,
  "batteryAlertSettings" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "locations" (
  "ownerUserId" TEXT,
  "groupId" TEXT NOT NULL,
  "deviceId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "deviceKeyVersion" INTEGER NOT NULL,
  "deviceData" TEXT,
  "locationData" TEXT,
  "locationHistory" TEXT,
  "status" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "personal_locations" (
  "ownerUserId" TEXT,
  "locationData" TEXT,
  "status" TEXT,
  "locationHistory" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "personal_ids" (
  "keyId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "encryptedCode" TEXT NOT NULL,
  "encryptedCodeUserData" TEXT,
  "userKeyVersion" INTEGER,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "personal_id_keys" (
  "keyId" TEXT,
  "ownerUserId" TEXT NOT NULL,
  "encryptedUserKeys" TEXT NOT NULL,
  "integrity" TEXT NOT NULL,
  "userKeyVersion" INTEGER,
  "encryptedCodeKeyData" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "blocked" (
  "ownerUserId" TEXT NOT NULL,
  "resourceId" TEXT NOT NULL,
  "resourceType" TEXT NOT NULL,
  "data" TEXT,
  "userKeyVersion" INTEGER,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "push_notifications" (
  "expiresAt" TEXT,
  "deviceId" TEXT,
  "eventId" TEXT,
  "readUserId" TEXT,
  "type" TEXT NOT NULL,
  "importance" TEXT NOT NULL,
  "content" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "location_focus" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "personal_history" (
  "ownerUserId" TEXT NOT NULL,
  "deviceId" TEXT NOT NULL,
  "dateIdentifier" TEXT NOT NULL,
  "historyData" TEXT NOT NULL,
  "historyKeyVersion" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "personal_history_keys" (
  "ownerUserId" TEXT NOT NULL,
  "historyKeyVersion" TEXT NOT NULL,
  "userKeyVersion" INTEGER NOT NULL,
  "encryptedHistoryKey" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_history" (
  "ownerUserId" TEXT,
  "groupId" TEXT NOT NULL,
  "locationId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "deviceId" TEXT,
  "dateIdentifier" TEXT NOT NULL,
  "historyData" TEXT NOT NULL,
  "historyKeyVersion" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_history_keys" (
  "ownerUserId" TEXT,
  "groupId" TEXT NOT NULL,
  "memberId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "historyKeyVersion" TEXT NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "encryptedHistoryKey" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_device_keys" (
  "groupId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "locationId" TEXT NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "deviceKeyVersion" INTEGER NOT NULL,
  "encryptedSenderKey" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "privacy_zones" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "userKeyVersion" INTEGER NOT NULL,
  "resourceData" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "places" (
  "deviceId" TEXT,
  "placeId" TEXT,
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "userKeyVersion" INTEGER,
  "private" INTEGER NOT NULL,
  "resourceData" TEXT NOT NULL,
  "isInPersonalSpace" INTEGER NOT NULL,
  "eventKeys" TEXT,
  "imagePath" TEXT,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "places_settings" (
  "groupId" TEXT NOT NULL,
  "placeId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "deviceId" TEXT,
  "alertData" TEXT NOT NULL,
"$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "users" (
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "email" TEXT NOT NULL UNIQUE,
  "passwordHash" TEXT NOT NULL,
  "name" TEXT NOT NULL DEFAULT '',
  "emailVerification" INTEGER NOT NULL DEFAULT 0,
  "prefs" TEXT NOT NULL DEFAULT '{}',
  "registration" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "passwordUpdate" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_keys" (
  "groupId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL DEFAULT 0,
  "encryptedGroupKey" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

CREATE TABLE IF NOT EXISTS "group_member_keys" (
  "groupId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "signedMembershipPublicKey" TEXT NOT NULL,
  "signedMemberKxPublicKey" TEXT,
  "ownerIdentityKey" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

-- personal_group_keys (from groupCreate.js / members.js — per-user encrypted
-- keys for a group; written on group creation and member join)
CREATE TABLE IF NOT EXISTS "personal_group_keys" (
  "ownerUserId" TEXT NOT NULL,
  "encryptedUserKeys" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "personalGroupKeyVersion" INTEGER NOT NULL,
  "userKeyVersion" INTEGER,
  "isArchived" INTEGER NOT NULL DEFAULT 0,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
);

-- Hot-path indexes (from the query patterns in the route handlers)
CREATE INDEX IF NOT EXISTS "idx_users_email" ON "users" (email);
CREATE INDEX IF NOT EXISTS "idx_user_keys_owner" ON "user_keys" (ownerUserId, userKeyVersion);
CREATE INDEX IF NOT EXISTS "idx_devices_owner" ON "devices" (ownerUserId, deviceId);
CREATE INDEX IF NOT EXISTS "idx_devices_device" ON "devices" (deviceId);
CREATE INDEX IF NOT EXISTS "idx_groups_owner" ON "groups" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_group_members_group" ON "group_members" (groupId);
CREATE INDEX IF NOT EXISTS "idx_group_members_owner" ON "group_members" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_group_keys_group" ON "group_keys" (groupId, memberUserId);
CREATE INDEX IF NOT EXISTS "idx_group_member_keys_group" ON "group_member_keys" (groupId, ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_group_device_keys" ON "group_device_keys" (groupId, memberUserId, locationId);
CREATE INDEX IF NOT EXISTS "idx_group_device_keys_owner" ON "group_device_keys" (groupId, ownerUserId, memberUserId);
CREATE INDEX IF NOT EXISTS "idx_group_history" ON "group_history" (groupId, dateIdentifier);
CREATE INDEX IF NOT EXISTS "idx_group_history_owner" ON "group_history" (ownerUserId, dateIdentifier);
CREATE INDEX IF NOT EXISTS "idx_group_history_keys" ON "group_history_keys" (groupId);
CREATE INDEX IF NOT EXISTS "idx_group_settings" ON "group_settings" (groupId, ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_personal_history" ON "personal_history" (ownerUserId, dateIdentifier);
CREATE INDEX IF NOT EXISTS "idx_personal_history_keys" ON "personal_history_keys" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_personal_ids" ON "personal_ids" (ownerUserId, keyId);
CREATE INDEX IF NOT EXISTS "idx_personal_id_keys" ON "personal_id_keys" (ownerUserId, keyId);
CREATE INDEX IF NOT EXISTS "idx_locations" ON "locations" (groupId, deviceId);
CREATE INDEX IF NOT EXISTS "idx_locations_owner" ON "locations" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_places" ON "places" (ownerUserId, placeId);
CREATE INDEX IF NOT EXISTS "idx_places_device" ON "places" (deviceId);
CREATE INDEX IF NOT EXISTS "idx_places_settings" ON "places_settings" (placeId);
CREATE INDEX IF NOT EXISTS "idx_personal_locations" ON "personal_locations" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_privacy_zones" ON "privacy_zones" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_push_notifications" ON "push_notifications" (deviceId);
CREATE INDEX IF NOT EXISTS "idx_push_notifications_read" ON "push_notifications" (readUserId, type);
CREATE INDEX IF NOT EXISTS "idx_timed_shares_expiry" ON "timed_shares" (expiresAt);

-- sessions (standalone server — bearer/cookie tokens, survive restarts)
CREATE TABLE IF NOT EXISTS "sessions" (
  "token" TEXT PRIMARY KEY,
  "userId" TEXT NOT NULL,
  "email" TEXT NOT NULL DEFAULT '',
  "expiry" TEXT NOT NULL
);

-- admin_sessions (admin panel logins — only the SHA-256 hash of the
-- session token is stored; the cookie value is a random session id,
-- never the admin token itself)
CREATE TABLE IF NOT EXISTS "admin_sessions" (
  "tokenHash" TEXT PRIMARY KEY,
  "createdAt" TEXT NOT NULL,
  "expiry" TEXT NOT NULL,
  "lastSeenAt" TEXT
);

CREATE INDEX IF NOT EXISTS "idx_admin_sessions_expiry" ON "admin_sessions" (expiry);

-- storage_files (client-encrypted blobs: profile photos, group images)
CREATE TABLE IF NOT EXISTS "storage_files" (
  "bucketId" TEXT NOT NULL,
  "fileId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL DEFAULT '',
  "mimeType" TEXT NOT NULL DEFAULT 'application/octet-stream',
  "size" INTEGER NOT NULL,
  "data" BLOB NOT NULL,
"$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
  PRIMARY KEY ("bucketId", "fileId")
);
CREATE INDEX IF NOT EXISTS "idx_storage_files_owner" ON "storage_files" (ownerUserId);
CREATE INDEX IF NOT EXISTS "idx_storage_files_group" ON "storage_files" (groupId);

-- sos_alerts (recent SOS/crash triggers, for circle acknowledgement)
CREATE TABLE IF NOT EXISTS "sos_alerts" (
  "$id" TEXT PRIMARY KEY,
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "reason" TEXT NOT NULL DEFAULT 'sos',
  "severity" TEXT,
  "createdAt" TEXT NOT NULL,
  "expiresAt" TEXT NOT NULL,
  "ackUserId" TEXT,
  "ackAt" TEXT
);
CREATE INDEX IF NOT EXISTS "idx_sos_alerts_owner" ON "sos_alerts" (ownerUserId, groupId, createdAt);

-- admin_audit (durable record of destructive/config admin actions)
CREATE TABLE IF NOT EXISTS "admin_audit" (
  "id" INTEGER PRIMARY KEY AUTOINCREMENT,
  "ts" TEXT NOT NULL,
  "op" TEXT NOT NULL,
  "target" TEXT NOT NULL DEFAULT '',
  "detail" TEXT NOT NULL DEFAULT ''
);

-- server_config (admin panel — operator-editable settings, one JSON blob)
CREATE TABLE IF NOT EXISTS "server_config" (
  "key" TEXT PRIMARY KEY,
  "value" TEXT NOT NULL
);

-- persistent rate-limit counters (auth guard / admin login limiter)
CREATE TABLE IF NOT EXISTS "rate_limits" (
  "key" TEXT PRIMARY KEY,
  "count" INTEGER NOT NULL,
  "windowStart" INTEGER NOT NULL,
  "windowSeconds" INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS "idx_rate_limits_window" ON "rate_limits" (windowStart);
