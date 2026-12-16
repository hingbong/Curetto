package app.curetto.player.core.database

import androidx.room3.ColumnTypeConverter
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Room 3 converter registration uses the @ColumnTypeConverter annotation. */
object StringListConverter {
    private val serializer = ListSerializer(String.serializer())

    @ColumnTypeConverter
    fun fromList(value: List<String>): String = Json.encodeToString(serializer, value)

    @ColumnTypeConverter
    fun toList(value: String): List<String> = Json.decodeFromString(serializer, value)
}
