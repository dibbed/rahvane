package io.rahvane.app

import android.content.Context

internal class OfflinePlanner(context: Context) {
    fun roads(): RoadMap = error("No offline pack")
    fun search(query: String, near: Coordinate?): List<Place> = error("No offline pack")
    fun plan(origin: Coordinate, destination: Coordinate): Plan = error("No offline pack")
}
