// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.BrandMark
import com.jancoo2013.videoplayer.R

/**
 * Optional, self-contained feature tour. The parent decides when to display it and
 * what to do after [onExit]; this composable never persists first-run state.
 *
 * Once C04 installs the entry point, it must create a fresh composition for each
 * deliberate replay. Android Back navigates to the previous page, and on the first
 * page it produces SKIPPED just like the visible "Пропустить" action.
 */
@Composable
internal fun OnboardingScreen(
    onExit: (OnboardingExit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    var exitSent by rememberSaveable { mutableStateOf(false) }
    val steps = OnboardingGuide.stages
    val stage = steps[stepIndex]
    val scrollState = rememberScrollState()
    LaunchedEffect(stepIndex) { scrollState.scrollTo(0) }

    fun apply(next: OnboardingProgress) {
        val outcome = next.outcome
        if (outcome == null) {
            stepIndex = next.index
        } else if (!exitSent) {
            // Do not fire the completion callback twice on rapid taps / Back.
            exitSent = true
            onExit(outcome)
        }
    }

    BackHandler(enabled = !exitSent) { apply(OnboardingProgress(stepIndex).back()) }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandMark()
                Spacer(Modifier.width(10.dp))
                Text("Stream Tube", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                TextButton(enabled = !exitSent, onClick = {
                    apply(OnboardingProgress(stepIndex).skip())
                }) {
                    Text("Пропустить")
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    Modifier.fillMaxWidth().widthIn(max = 560.dp)
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .studioPanel(radius = 24.dp).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Text(
                        "Шаг ${stepIndex + 1} из ${steps.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        steps.indices.forEach { index ->
                            Box(
                                Modifier.weight(1f).height(5.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        if (index <= stepIndex) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    )
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.size(90.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "${stepIndex + 1}",
                            style = MaterialTheme.typography.displayMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(stage.title, style = MaterialTheme.typography.headlineMedium)
                    Text(stage.introduction, style = MaterialTheme.typography.bodyLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        stage.details.forEach { detail ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    Modifier.padding(top = 8.dp).size(7.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                Text(
                                    detail,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    enabled = !exitSent && stepIndex > 0,
                    onClick = { apply(OnboardingProgress(stepIndex).back()) }
                ) {
                    Text("Назад")
                }
                Spacer(Modifier.weight(1f))
                Button(
                    enabled = !exitSent,
                    onClick = { apply(OnboardingProgress(stepIndex).next()) }
                ) {
                    Text(when (stepIndex) {
                        steps.lastIndex -> "Начать"
                        else -> "Далее"
                    })
                }
            }
        }
    }
}
