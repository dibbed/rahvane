package io.rahvane.app

import android.content.Context

internal class OfflinePlanner(context: Context, region: OfflineRegion? = null) {
    companion object {
        fun regions(context: Context): List<OfflineRegion> = emptyList()
    }
    fun installed(): Boolean = false
    fun install(input: java.io.InputStream): Unit = input.use { error("No offline pack") }
    fun remove(): Unit = error("No offline pack")
    fun download(url: String, paused: () -> Boolean, progress: (Long) -> Unit): DownloadResult = error("No offline pack")
    fun clearDownload(): Unit = error("No offline pack")
    fun roads(): RoadMap = error("No offline pack")
    fun search(query: String, near: Coordinate?): List<Place> = error("No offline pack")
    fun plan(origin: Coordinate, destination: Coordinate): Plan = error("No offline pack")
}
