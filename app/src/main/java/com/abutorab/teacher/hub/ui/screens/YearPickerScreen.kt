package com.abutorab.teacher.hub.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abutorab.teacher.hub.domain.buildAvailableYears

fun Int.toBengaliNumerals(): String {
    val bengaliDigits = arrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
    return this.toString().map { char ->
        if (char.isDigit()) bengaliDigits[char - '0'] else char
    }.joinToString("")
}

private fun formatTermLabel(term: String): String = when (term) {
    "ARDHOBARSHIK" -> "অর্ধবার্ষিক"
    "BARSHIK" -> "বার্ষিক"
    "SOMONNITO" -> "সমন্বিত"
    else -> term
}

@Composable
fun YearPickerScreen(
    years: List<Int> = buildAvailableYears(),
    continueSession: Pair<Int, String>? = null,
    onContinue: ((Pair<Int, String>) -> Unit)? = null,
    onYearSelected: (Int) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (continueSession != null && onContinue != null) {
                val (lastYear, lastTerm) = continueSession
                Button(
                    onClick = { onContinue(continueSession) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("continue_last_session_button")
                ) {
                    Text(
                        text = "Continue: $lastYear - ${formatTermLabel(lastTerm)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            } else {
                Spacer(modifier = Modifier.height(16.dp))
            }

            Text(
                text = "শিক্ষাবর্ষ নির্বাচন করুন",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(years) { year ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.5f)
                            .clickable { onYearSelected(year) }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Text(
                                text = year.toBengaliNumerals(),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }
    }
}
