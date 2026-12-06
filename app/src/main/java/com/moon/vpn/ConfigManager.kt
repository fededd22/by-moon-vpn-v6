package com.moon.vpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Manages persisted tunnel profiles (Trojan, VLESS, VMess), active selection,
 * imports, edits, deletions, and fallback to the bundled asset profile.
 */
object ConfigManager {
    private const val BUILTIN_PROFILE_ID = "builtin-youtube-trojan"
    const val BUILTIN_WORK_PROFILE_ID = "builtin-freenet-moon-work"
    const val BUILTIN_WORK_DARKTUNNEL_URI =
        "darktunnel://eyJ0eXBlIjoiVkxFU1MiLCJuYW1lIjoiZnJlZSBuZXQgbW9vbih3b3JrKSIsInZsZXNzVHVubmVsQ29uZmlnIjp7InYycmF5Q29uZmlnIjp7Imhvc3QiOiJnb29nbGUuY29tIiwicG9ydCI6NDQzLCJ1dWlkIjoiZDJjYjgxODEtMjMzYy00ZDE4LTk5NzItOGExYjA0ZGIwMDQ0Iiwic2VydmVyTmFtZUluZGljYXRpb24iOiJ5dDMuZ2dwaHQuY29tIiwid3NQYXRoIjoiL2J5X21vb24iLCJ3c0hlYWRlckhvc3QiOiJnY3A1LW1vb24tcGFuZWwtNzM4NTI1MzM3MTk1LmV1cm9wZS13ZXN0Mi5ydW4uYXBwIn0sImluamVjdENvbmZpZyI6eyJlbmFibGVkIjp0cnVlLCJtb2RlIjoiRElSRUNUX1NOSSIsInNlcnZlck5hbWVJbmRpY2F0aW9uIjoieXQzLmdncGh0LmNvbSIsInByb3h5SG9zdCI6IjE1Ny4yNDAuOS4zOSIsInBheWxvYWQiOiJDT05ORUNUIHl0My5nZ3BodC5jb206NDQzIEhUVFAvMS4xW2NybGZdeC1jb25uZWN0ZWQtdG86IDM4Ljg5LjE0Mi4xNTNbY3JsZl1wcm94eS1jb25uZWN0aW9uOiBrZWVwLWFsaXZlW2NybGZdY29ubmVjdGlvbjoga2VlcC1hbGl2ZVtjcmxmXXVzZXItYWdlbnQ6IEZCQVYvMC4wW2NybGZdeC1pb3JnLWJzaWQ6IEBhY2Nib3RzZXJbY3JsZl1bY3JsZl0ifX19"
    private const val PROFILES_PREFS_NAME = "moon_vpn_profiles_store"
    private const val KEY_PROFILES_JSON = "profiles_json"
    private const val KEY_ACTIVE_ID = "active_profile_id"
    private const val KEY_INITIALIZED = "initialized_v3_empty"
    private const val KEY_BUILTIN_WORK_SEEDED = "seeded_darktunnel_work_v1"

    fun buildBuiltInWorkProfile(): TunnelProfile? {
        val parsed = ConfigParser.parseDarkTunnelUri(BUILTIN_WORK_DARKTUNNEL_URI) ?: return null
        return parsed.copy(
            id = BUILTIN_WORK_PROFILE_ID,
            rawClientName = "${parsed.protocol.label} • ${parsed.v2rayConfig.host}:${parsed.v2rayConfig.port}",
            isBuiltIn = true,
            isCustomOverride = false,
            isLocked = false
        )
    }

    @Synchronized
    fun ensureInitialized(context: Context) {
        val prefs = context.getSharedPreferences(PROFILES_PREFS_NAME, Context.MODE_PRIVATE)
        val alreadyInitialized = prefs.getBoolean(KEY_INITIALIZED, false)
        val alreadySeededWork = prefs.getBoolean(KEY_BUILTIN_WORK_SEEDED, false)
        if (alreadyInitialized && alreadySeededWork) return

        val existingRaw = prefs.getString(KEY_PROFILES_JSON, null).orEmpty()
        val migrated = if (existingRaw.isNotBlank()) {
            ConfigParser.parseJsonProfiles(existingRaw)
                .filterNot { it.id == BUILTIN_PROFILE_ID }
                .toMutableList()
        } else {
            mutableListOf()
        }

        if (!alreadySeededWork) {
            val builtInWork = buildBuiltInWorkProfile()
            if (builtInWork != null && migrated.none {
                    it.id == BUILTIN_WORK_PROFILE_ID ||
                        it.displayName.equals(builtInWork.displayName, ignoreCase = true)
                }
            ) {
                migrated.add(0, builtInWork)
            }
        }

        val activeId = prefs.getString(KEY_ACTIVE_ID, null)
            ?.takeIf { id -> migrated.any { it.id == id } }
            ?: migrated.firstOrNull()?.id

        saveProfilesInternal(context, migrated, activeId)
    }

    @Synchronized
    fun loadProfiles(context: Context): List<TunnelProfile> {
        ensureInitialized(context)
        val prefs = context.getSharedPreferences(PROFILES_PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PROFILES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return ConfigParser.parseJsonProfiles(raw)
    }

    @Synchronized
    fun getActiveProfileId(context: Context): String? {
        ensureInitialized(context)
        val prefs = context.getSharedPreferences(PROFILES_PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ACTIVE_ID, null)
    }

    @Synchronized
    fun loadProfile(context: Context): TunnelProfile? {
        val profiles = loadProfiles(context)
        val activeId = getActiveProfileId(context)
        return profiles.firstOrNull { it.id == activeId }
            ?: profiles.firstOrNull()
    }

    @Synchronized
    fun setActiveProfile(context: Context, profileId: String): TunnelProfile? {
        val profiles = loadProfiles(context)
        val target = profiles.firstOrNull { it.id == profileId }
            ?: profiles.firstOrNull()
        context.getSharedPreferences(PROFILES_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_ID, target?.id)
            .apply()
        return target
    }

    @Synchronized
    fun addImportedProfiles(context: Context, imported: List<TunnelProfile>): List<TunnelProfile> {
        if (imported.isEmpty()) return loadProfiles(context)
        val existing = loadProfiles(context).toMutableList()
        val existingIds = existing.mapTo(mutableSetOf()) { it.id }
        var firstAddedId: String? = null
        for (item in imported) {
            val candidateId = item.id.takeIf { it.isNotBlank() && !existingIds.contains(it) }
                ?: UUID.randomUUID().toString()
            existingIds.add(candidateId)
            val normalized = item.copy(
                id = candidateId,
                isCustomOverride = true,
                isBuiltIn = false
            )
            existing.add(normalized)
            if (firstAddedId == null) firstAddedId = normalized.id
        }
        val activeId = getActiveProfileId(context)?.takeIf { id -> existing.any { it.id == id } }
            ?: firstAddedId
        saveProfilesInternal(context, existing, activeId)
        return existing
    }

    @Synchronized
    fun updateProfile(context: Context, updated: TunnelProfile): List<TunnelProfile> {
        val current = loadProfiles(context).toMutableList()
        val idx = current.indexOfFirst { it.id == updated.id }
        if (idx >= 0 && current[idx].isLocked) {
            return current
        }
        val normalized = updated.copy(
            rawClientName = if (updated.isLocked) {
                "${updated.protocol.label} • Moon Locked"
            } else {
                "${updated.protocol.label} • ${updated.v2rayConfig.host}:${updated.v2rayConfig.port}"
            },
            isCustomOverride = true,
            isBuiltIn = false
        )
        if (idx >= 0) {
            current[idx] = normalized
        } else {
            current.add(normalized)
        }
        val activeId = getActiveProfileId(context) ?: normalized.id
        saveProfilesInternal(context, current, activeId)
        return current
    }

    @Synchronized
    fun deleteProfile(context: Context, profileId: String): List<TunnelProfile> {
        val remaining = loadProfiles(context).filterNot { it.id == profileId }
        val currentActive = getActiveProfileId(context)
        val nextActive = if (currentActive == profileId) {
            remaining.firstOrNull()?.id
        } else {
            currentActive
        }
        saveProfilesInternal(context, remaining, nextActive)
        return remaining
    }

    private fun saveProfilesInternal(
        context: Context,
        profiles: List<TunnelProfile>,
        activeId: String?
    ) {
        val arr = JSONArray()
        for (p in profiles) {
            arr.put(ConfigParser.toJsonObject(p))
        }
        context.getSharedPreferences(PROFILES_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILES_JSON, arr.toString())
            .putString(KEY_ACTIVE_ID, activeId)
            .putBoolean(KEY_INITIALIZED, true)
            .putBoolean(KEY_BUILTIN_WORK_SEEDED, true)
            .apply()
    }
}
