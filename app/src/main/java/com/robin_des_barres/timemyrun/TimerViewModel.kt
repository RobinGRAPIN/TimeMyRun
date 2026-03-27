package com.robin_des_barres.timemyrun

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class TimerViewModel(application: Application) : AndroidViewModel(application) {
    private val timerDao = AppDatabase.getDatabase(application).timerDao()
    val allTimers: Flow<List<TimerEntity>> = timerDao.getAllTimers()

    fun insert(timer: TimerEntity) = viewModelScope.launch {
        timerDao.insertTimer(timer)
    }

    fun update(timer: TimerEntity) = viewModelScope.launch {
        timerDao.updateTimer(timer)
    }

    fun delete(timer: TimerEntity) = viewModelScope.launch {
        timerDao.deleteTimer(timer)
    }

    fun duplicate(timer: TimerEntity) = viewModelScope.launch {
        val newTimer = timer.copy(id = 0, name = "${timer.name} (Copy)")
        timerDao.insertTimer(newTimer)
    }
}
