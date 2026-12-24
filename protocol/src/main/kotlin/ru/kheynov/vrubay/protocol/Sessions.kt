package ru.kheynov.vrubay.protocol

import kotlinx.serialization.Serializable

@Serializable enum class Role { GUEST, OWNER, TV }
@Serializable data class Profile(val id: String, val name: String, val emoji: String)
@Serializable data class Identity(val role: Role, val profile: Profile)
@Serializable data class Guest(val name: String, val emoji: String)
@Serializable data class Pairing(val token: String) {
    override fun toString() = "Pairing([redacted])"
}
@Serializable data class Problem(val error: String)
@Serializable data class OwnerDevice(val profile: Profile, val pairedAt: Long)
