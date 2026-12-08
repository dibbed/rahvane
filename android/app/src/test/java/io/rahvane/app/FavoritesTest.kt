package io.rahvane.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FavoritesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun explicitFavoritesRoundTripAndDelete() {
        val store = FavoriteStore(folder.root)
        val place = Favorite("خانه", Coordinate(36.84, 54.43))
        assertTrue(store.read().isEmpty())
        store.save(listOf(place))
        assertEquals(listOf(place), FavoriteStore(folder.root).read())
        assertThrows(IllegalArgumentException::class.java) { store.save(listOf(place, place)) }
        assertEquals(listOf(place), store.read())
        store.deleteAll()
        assertTrue(store.read().isEmpty())
    }

    @Test fun rejectsInvalidCoordinatesAndLabels() {
        assertThrows(IllegalArgumentException::class.java) {
            parseFavorites("""{"schema":1,"favorites":[{"name":"x","lat":91,"lon":0}]}""")
        }
        assertThrows(IllegalArgumentException::class.java) { Favorite("", Coordinate(0.0, 0.0)) }
    }
}
