package ru.kheynov.vrubay.server.application

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private val rng = SecureRandom()
private val encoder = Base64.getUrlEncoder().withoutPadding()
internal fun secret() = encoder.encodeToString(ByteArray(32).also(rng::nextBytes))
internal fun digest(value: String): String =
    encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
