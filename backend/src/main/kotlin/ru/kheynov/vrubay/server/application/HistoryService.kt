package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*

internal class HistoryService(private val db: HistoryReader) {
    fun played(partyId: String): List<ResultEntry> = db.results(partyId).asReversed().filter {
        it.outcome == Outcome.ENDED || it.outcome == Outcome.SKIPPED || it.outcome == Outcome.INTERRUPTED
    }

    fun archive(user: Identity): List<History> {
        owner(user)
        return db.history()
    }

    fun results(user: Identity, partyId: String): List<ResultEntry> {
        owner(user)
        return db.results(partyId)
    }
}
