package ru.kheynov.vrubay.server.application

import kotlinx.coroutines.channels.Channel
import ru.kheynov.vrubay.core.PartyState

/** Only a wake-up is conflated. The committed party is the durable list of missing titles. */
internal class MetadataQueue {
    private val signals = Channel<Unit>(Channel.CONFLATED)

    fun changed() { signals.trySend(Unit) }

    suspend fun consume(snapshot: () -> PartyState?, process: suspend (String) -> Unit) {
        val attempted = mutableSetOf<String>()
        for (signal in signals) {
            val state = snapshot()
            val missing = (listOfNotNull(state?.current?.order) + state?.queue.orEmpty())
                .filter { it.title == null }.mapTo(linkedSetOf()) { it.media.externalId }
            attempted.retainAll(missing)
            for (id in missing) {
                if (attempted.add(id)) process(id)
            }
        }
    }
}
