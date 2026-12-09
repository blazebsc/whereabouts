-- Whereabouts Server schema
-- Ported mechanically from backend/provision/provision.mjs (the Appwrite contract).
-- SQLite dialect; PRAGMAs applied at boot in Go.

-- user_keys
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
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- timed_shares
CREATE TABLE IF NOT EXISTS "timed_shares" (
  "ownerUserId" TEXT NOT NULL,
  "payload" TEXT NOT NULL,
  "expiresAt" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- plans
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
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- devices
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
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- groups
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
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- group_members
CREATE TABLE IF NOT EXISTS "group_members" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "verification" TEXT NOT NULL,
  "resourceData" TEXT NOT NULL,
  "paralinoId" TEXT,
  "locationIds" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- group_settings
CREATE TABLE IF NOT EXISTS "group_settings" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "memberIntegrity" TEXT NOT NULL,
  "groupIntegrity" TEXT,
  "memberIntegrityUserKeyVersion" INTEGER NOT NULL,
  "groupIntegrityUserKeyVersion" INTEGER,
  "batteryAlertSettings" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- locations
CREATE TABLE IF NOT EXISTS "locations" (
  "groupId" TEXT NOT NULL,
  "deviceId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "deviceKeyVersion" INTEGER NOT NULL,
  "deviceData" TEXT,
  "locationData" TEXT,
  "locationHistory" TEXT,
  "status" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- personal_locations
CREATE TABLE IF NOT EXISTS "personal_locations" (
  "locationData" TEXT,
  "status" TEXT,
  "locationHistory" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- personal_ids
CREATE TABLE IF NOT EXISTS "personal_ids" (
  "keyId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "encryptedCode" TEXT NOT NULL,
  "encryptedCodeUserData" TEXT,
  "userKeyVersion" INTEGER,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- personal_id_keys
CREATE TABLE IF NOT EXISTS "personal_id_keys" (
  "ownerUserId" TEXT NOT NULL,
  "encryptedUserKeys" TEXT NOT NULL,
  "integrity" TEXT NOT NULL,
  "userKeyVersion" INTEGER,
  "encryptedCodeKeyData" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- blocked
CREATE TABLE IF NOT EXISTS "blocked" (
  "ownerUserId" TEXT NOT NULL,
  "resourceId" TEXT NOT NULL,
  "resourceType" TEXT NOT NULL,
  "data" TEXT,
  "userKeyVersion" INTEGER,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- push_notifications
CREATE TABLE IF NOT EXISTS "push_notifications" (
  "expiresAt" TEXT,
  "deviceId" TEXT,
  "eventId" TEXT,
  "type" TEXT NOT NULL,
  "importance" TEXT NOT NULL,
  "content" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- location_focus
CREATE TABLE IF NOT EXISTS "location_focus" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- personal_history
CREATE TABLE IF NOT EXISTS "personal_history" (
  "ownerUserId" TEXT NOT NULL,
  "deviceId" TEXT NOT NULL,
  "dateIdentifier" TEXT NOT NULL,
  "historyData" TEXT NOT NULL,
  "historyKeyVersion" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- personal_history_keys
CREATE TABLE IF NOT EXISTS "personal_history_keys" (
  "ownerUserId" TEXT NOT NULL,
  "historyKeyVersion" TEXT NOT NULL,
  "userKeyVersion" INTEGER NOT NULL,
  "encryptedHistoryKey" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- group_history
CREATE TABLE IF NOT EXISTS "group_history" (
  "groupId" TEXT NOT NULL,
  "locationId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "deviceId" TEXT,
  "dateIdentifier" TEXT NOT NULL,
  "historyData" TEXT NOT NULL,
  "historyKeyVersion" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- group_history_keys
CREATE TABLE IF NOT EXISTS "group_history_keys" (
  "groupId" TEXT NOT NULL,
  "memberId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "historyKeyVersion" TEXT NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "encryptedHistoryKey" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- group_device_keys
CREATE TABLE IF NOT EXISTS "group_device_keys" (
  "groupId" TEXT NOT NULL,
  "memberUserId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "locationId" TEXT NOT NULL,
  "memberKeyVersion" INTEGER NOT NULL,
  "deviceKeyVersion" INTEGER NOT NULL,
  "encryptedSenderKey" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- privacy_zones
CREATE TABLE IF NOT EXISTS "privacy_zones" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "userKeyVersion" INTEGER NOT NULL,
  "resourceData" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- places
CREATE TABLE IF NOT EXISTS "places" (
  "ownerUserId" TEXT NOT NULL,
  "groupId" TEXT NOT NULL,
  "groupKeyVersion" INTEGER NOT NULL,
  "userKeyVersion" INTEGER,
  "private" INTEGER NOT NULL,
  "resourceData" TEXT NOT NULL,
  "isInPersonalSpace" INTEGER NOT NULL,
  "eventKeys" TEXT,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);

-- places_settings
CREATE TABLE IF NOT EXISTS "places_settings" (
  "groupId" TEXT NOT NULL,
  "placeId" TEXT NOT NULL,
  "ownerUserId" TEXT NOT NULL,
  "deviceId" TEXT,
  "alertData" TEXT NOT NULL,
  "$id" TEXT PRIMARY KEY DEFAULT (lower(hex(randomblob(16)))),
  "$createdAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now')),
  "$updatedAt" TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%S.%fZ','now'))
);
