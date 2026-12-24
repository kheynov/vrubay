package ru.kheynov.vrubay.protocol

import kotlinx.serialization.Serializable

@Serializable enum class Role { GUEST, TV }
@Serializable data class Profile(val id: String, val name: String, val emoji: String)
@Serializable data class Identity(val role: Role, val profile: Profile)
@Serializable data class Guest(val name: String, val emoji: String)
@Serializable data class Problem(val error: String)
