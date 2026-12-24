package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*

internal class HistoryService(private val db: HistoryReader) {
    fun played(partyId: String): List<ResultEntry> = db.results(partyId).asReversed().filter {
        it.outcome == Outcome.ENDED || it.outcome == Outcome.SKIPPED || it.outcome == Outcome.INTERRUPTED
    }
}
