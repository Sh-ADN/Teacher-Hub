package com.abutorab.teacher.hub

import android.database.sqlite.SQLiteException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.abutorab.teacher.hub.data.TeacherDatabase
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.ui.screens.MainScreen
import com.abutorab.teacher.hub.ui.screens.TermPickerScreen
import com.abutorab.teacher.hub.ui.screens.YearPickerScreen
import com.abutorab.teacher.hub.ui.theme.TeacherHubTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface DatabaseOpenState {
    data object Checking : DatabaseOpenState
    data object Ready : DatabaseOpenState
    data object UpgradeFailed : DatabaseOpenState
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appContext = LocalContext.current.applicationContext
            var dbState by remember { mutableStateOf<DatabaseOpenState>(DatabaseOpenState.Checking) }

            LaunchedEffect(Unit) {
                dbState = withContext(Dispatchers.IO) {
                    try {
                        TeacherDatabase.getDatabase(appContext).openHelper.writableDatabase
                        DatabaseOpenState.Ready
                    } catch (_: IllegalStateException) {
                        DatabaseOpenState.UpgradeFailed
                    } catch (_: SQLiteException) {
                        DatabaseOpenState.UpgradeFailed
                    }
                }
            }

            when (dbState) {
                DatabaseOpenState.Checking -> {
                    TeacherHubTheme(darkTheme = isSystemInDarkTheme()) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }

                DatabaseOpenState.UpgradeFailed -> {
                    TeacherHubTheme(darkTheme = isSystemInDarkTheme()) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Your old data could not be upgraded automatically. Do not uninstall this app or clear its data. Keep it installed and contact the developer.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                DatabaseOpenState.Ready -> {
                    val viewModel: TeacherViewModel = viewModel()
                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner, viewModel) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_START) {
                                viewModel.retryFailedSyncIfNeeded()
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                        }
                    }
                    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
                    val selectedYearInt by viewModel.selectedYearInt.collectAsStateWithLifecycle()
                    val selectedTerm by viewModel.selectedTerm.collectAsStateWithLifecycle()
                    val availableYears by viewModel.availableYears.collectAsStateWithLifecycle()
                    val rememberedSession by viewModel.rememberedSession.collectAsStateWithLifecycle()

                    val isDark = when (themeMode) {
                        "dark" -> true
                        "light" -> false
                        else -> isSystemInDarkTheme()
                    }

                    TeacherHubTheme(darkTheme = isDark) {
                        var sessionPicked by rememberSaveable { mutableStateOf(false) }
                        var tempPickedYear by rememberSaveable { mutableStateOf<Int?>(null) }
                        var lastYear by rememberSaveable { mutableStateOf(selectedYearInt) }
                        var lastTerm by rememberSaveable { mutableStateOf(selectedTerm) }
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
                                    YearPickerScreen(
                                        years = availableYears,
                                        continueSession = rememberedSession,
                                        onContinue = { (year, term) ->
                                            lastYear = year
                                            lastTerm = term
                                            viewModel.setYearAndTerm(year, term)
                                            sessionPicked = true
                                        },
                                        onYearSelected = { year ->
                                            tempPickedYear = year
                                        }
                                    )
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
    }
}
