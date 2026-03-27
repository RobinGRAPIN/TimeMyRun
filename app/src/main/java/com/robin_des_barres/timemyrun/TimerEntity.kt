package com.robin_des_barres.timemyrun

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

data class AdditionalSound(
    val id: String,
    val name: String,
    val uri: String,
    val startTimeMillis: Long = 0,
    val triggerTimeMillis: Long = 0
)

class Converters {
    @TypeConverter
    fun fromAdditionalSoundList(value: List<AdditionalSound>?): String {
        return Gson().toJson(value ?: emptyList<AdditionalSound>())
    }

    @TypeConverter
    fun toAdditionalSoundList(value: String?): List<AdditionalSound> {
        if (value.isNullOrEmpty()) return emptyList()
        val listType = object : TypeToken<List<AdditionalSound>>() {}.type
        return Gson().fromJson(value, listType) ?: emptyList()
    }
}

@Entity(tableName = "timers")
@TypeConverters(Converters::class)
data class TimerEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val minutes: Int,
    val seconds: Int,
    val musicUri: String? = null,
    val musicName: String? = null,
    val musicStartTimeMillis: Long = 0,
    val additionalSounds: List<AdditionalSound> = emptyList()
)
