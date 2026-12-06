package com.moon.vpn

import java.util.UUID

enum class TunnelProtocol(val label: String) {
    TROJAN("TROJAN"),
    VLESS("VLESS"),
    VMESS("VMESS");

    companion object {
        fun fromString(raw: String?): TunnelProtocol {
            return when (raw?.trim()?.uppercase()) {
                "VLESS" -> VLESS
                "VMESS" -> VMESS
                else -> TROJAN
            }
        }
    }
}

enum class InjectMode(val key: String) {
    DIRECT_SNI("DIRECT_SNI"),
    PROXY_PAYLOAD("PROXY_PAYLOAD"),
    DIRECT_PAYLOAD("DIRECT_PAYLOAD");

    companion object {
        fun fromString(raw: String?): InjectMode {
            return when (raw?.trim()?.uppercase()) {
                "PROXY_PAYLOAD", "PROXY", "HTTP_PROXY", "PROXY_SSL", "SSL_PROXY" -> PROXY_PAYLOAD
                "DIRECT_PAYLOAD", "DIRECT", "HTTP_DIRECT" -> DIRECT_PAYLOAD
                "DIRECT_SNI", "SNI", "SSL" -> DIRECT_SNI
                else -> PROXY_PAYLOAD
            }
        }
    }
}

data class InjectConfig(
    val enabled: Boolean = false,
    val mode: String = InjectMode.PROXY_PAYLOAD.key,
    val proxyHost: String = "",
    val proxyPort: Int = 80,
    val payload: String = "",
    val serverNameIndication: String = ""
) {
    val injectMode: InjectMode
        get() = InjectMode.fromString(mode)

    val hasData: Boolean
        get() = enabled || proxyHost.isNotBlank() || payload.isNotBlank() || serverNameIndication.isNotBlank()
}

data class V2rayConfig(
    val host: String,
    val port: Int,
    val uuid: String,
    val transportNetwork: String,
    val serverNameIndication: String,
    val wsPath: String,
    val wsHeaderHost: String,
    val security: String = "tls",
    val encryption: String = "none",
    val alterId: Int = 0
)

data class TunnelProfile(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val rawClientName: String,
    val tunnelType: String,
    val v2rayConfig: V2rayConfig,
    val injectConfig: InjectConfig = InjectConfig(),
    val isCustomOverride: Boolean = false,
    val isBuiltIn: Boolean = false,
    val isLocked: Boolean = false
) {
    val protocol: TunnelProtocol
        get() = TunnelProtocol.fromString(tunnelType)

    fun effectiveSni(): String {
        if (injectConfig.enabled && injectConfig.serverNameIndication.isNotBlank()) {
            return injectConfig.serverNameIndication.trim()
        }
        return v2rayConfig.serverNameIndication.trim()
    }
}

sealed interface PingState {
    data object Idle : PingState
    data object Testing : PingState
    data class Reachable(val latencyMs: Long) : PingState
    data class Unreachable(val reason: String) : PingState
}

sealed interface MoonImportResult {
    data class Success(val profiles: List<TunnelProfile>) : MoonImportResult
    data class PasswordRequired(val rawPayload: String) : MoonImportResult
    data class WrongPassword(val rawPayload: String) : MoonImportResult
    data object InvalidFormat : MoonImportResult
}
