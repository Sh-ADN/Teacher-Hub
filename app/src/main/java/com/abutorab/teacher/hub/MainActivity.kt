package com.abutorab.teacher.hub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.ui.screens.MainScreen
import com.abutorab.teacher.hub.ui.screens.TermPickerScreen
import com.abutorab.teacher.hub.ui.screens.YearPickerScreen
import com.abutorab.teacher.hub.ui.theme.TeacherHubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: TeacherViewModel = viewModel()
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val selectedYearInt by viewModel.selectedYearInt.collectAsStateWithLifecycle()
            val selectedTerm by viewModel.selectedTerm.collectAsStateWithLifecycle()

            val isDark = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }

            TeacherHubTheme(darkTheme = isDark) {
                var sessionPicked by rememberSaveable { mutableStateOf(false) }
                var tempPickedYear by rememberSaveable { mutableStateOf<Int?>(null) }
                var lastYear by rememberSaveable { mutableStateOf(2026) }
                var lastTerm by rememberSaveable { mutableStateOf("ARDHOBARSHIK") }
                var restored by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    if (sessionPicked) {
                        viewModel.setYearAndTerm(lastYear, lastTerm)
                    }
                    restored = true
                }

                LaunchedEffect(restored, selectedYearInt, selectedTerm) {
                    if (restored && sessionPicked) {
                        lastYear = selectedYearInt
                        lastTerm = selectedTerm
                    }
                }

                when {
                    !sessionPicked -> {
                        if (tempPickedYear == null) {
                            YearPickerScreen(onYearSelected = { year ->
                                tempPickedYear = year
                            })
                        } else {
                            TermPickerScreen(
                                selectedYear = tempPickedYear!!,
                                onTermSelected = { term ->
                                    lastYear = tempPickedYear!!
                                    lastTerm = term
                                    viewModel.setYearAndTerm(tempPickedYear!!, term)
                                    sessionPicked = true
                                },
                                onBack = { tempPickedYear = null }
                            )
                        }
                    }
                    else -> {
                        MainScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }
}
