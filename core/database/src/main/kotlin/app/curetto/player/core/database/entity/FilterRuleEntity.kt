package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "filter_rules")
data class FilterRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val pattern: String,
    val matchType: String,
    val targetField: String,
    val maxDurationSec: Int? = null,
    val isEnabled: Boolean = true,
    val isPreset: Boolean = false
)
