package ru.kheynov.vrubay.application

import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal interface Settings {
    suspend fun last(): String?
    suspend fun save(origin: String)
    suspend fun token(origin: String): String
}

internal fun connectionError(error: Throwable): String = when (error) {
    is HttpFailure -> when (error.status) {
        409 -> "Другой телевизор уже подключён"
        401, 403 -> "Нет доступа. Проверьте сеть и адрес сервера"
        404, 405, 426 -> "Обновите сервер или приложение «Врубай»"
        else -> "Сервер ответил HTTP ${error.status}"
    }
    is SerializationException -> "Проверьте адрес и версию «Врубая»"
    is UnknownHostException -> "Адрес сервера не найден. Проверьте DNS"
    is SSLException -> "Проверьте сертификат HTTPS и время на телевизоре"
    is SecurityException -> "Разрешите доступ к локальной сети в настройках «Врубая»"
    is IOException -> "Нет связи с сервером. Проверьте сеть"
    else -> "Проверьте адрес сервера"
}
