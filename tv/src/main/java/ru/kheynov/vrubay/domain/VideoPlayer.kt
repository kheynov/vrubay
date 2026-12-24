package ru.kheynov.vrubay.domain

import ru.kheynov.vrubay.protocol.*

internal interface VideoPlayer {
    fun load(playback: Playback)
    fun command(command: Transport)
    fun hold()
    fun stop()
}
