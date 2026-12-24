package ru.kheynov.vrubay.application

import ru.kheynov.vrubay.protocol.ServerMessage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** The first connection opens the party; reconnects only resume the stream. */
internal class TvConnection(private val client: TvGateway) {
    private var initialOpen = true

    suspend fun collect(message: (ServerMessage) -> Unit, disconnected: (String) -> Unit) {
        var backoff = 1000L
        while (currentCoroutineContext().isActive) {
            val status = try {
                client.register()
                if (initialOpen) {
                    client.open()
                    initialOpen = false
                }
                client.messages().collect {
                    backoff = 1000L
                    message(it)
                }
                "Восстанавливаем соединение…"
            } catch (failure: HttpFailure) {
                when (failure.status) {
                    401, 404, 405 -> "Обновите сервер «Врубай»"
                    409 -> "Другой телевизор уже подключён"
                    403 -> "Нет доступа · проверьте домашний Wi-Fi"
                    else -> "Сервер ответил HTTP ${failure.status} · повторяем…"
                }
            } catch (_: UnknownHostException) {
                "Адрес сервера не найден · проверьте DNS"
            } catch (_: SSLException) {
                "Проверьте HTTPS и время на телевизоре"
            } catch (_: IOException) {
                "Нет связи с сервером · повторяем…"
            } catch (_: SerializationException) {
                "Проверьте версию сервера"
            }
            disconnected(status)
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15000)
        }
    }
}
