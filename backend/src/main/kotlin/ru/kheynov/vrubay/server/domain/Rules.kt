package ru.kheynov.vrubay.server.domain

import ru.kheynov.vrubay.protocol.*
import java.util.UUID

internal class ProblemException(val error: String, val status: Int) : RuntimeException(error)
internal fun reject(code: String, status: Int = 400): Nothing = throw ProblemException(code, status)
internal fun newId() = UUID.randomUUID().toString()

internal const val IDLE_MS = 2 * 60 * 60 * 1000L

internal fun profileFor(id: String, input: Guest): Profile {
    val name = input.name.trim()
    val emoji = input.emoji.trim()
    if (name.length !in 1..48 || emoji.length !in 1..24 || (name + emoji).any(Char::isISOControl)) {
        reject("invalid_profile")
    }
    return Profile(id, name, emoji)
}

internal fun owner(user: Identity) {
    if (user.role != Role.OWNER) reject("owner_required", 403)
}
