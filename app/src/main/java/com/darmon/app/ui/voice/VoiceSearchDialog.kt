package com.darmon.app.ui.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.voice.VoiceQuery
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenLight
import kotlinx.coroutines.delay

/**
 * Состояние прослушивания для экрана.
 */
sealed interface VoiceUiState {
    data object Idle : VoiceUiState
    data object Listening : VoiceUiState
    data class Heard(val text: String) : VoiceUiState
    data class Failed(val messageRes: Int) : VoiceUiState
}

/**
 * Диалог голосового поиска.
 *
 * Как это работает для кассира:
 *  1. Нажимает микрофон в строке поиска.
 *  2. Говорит: «пять парацетамол».
 *  3. Приложение показывает, что услышало, и что пойдёт в поиск.
 *  4. «В поиск» — запрос подставляется в строку (и количество, если названо).
 *
 * Почему не системный диалог распознавания: он закрывается сам и не даёт
 * подтвердить фразу; на шумной кассе это лотерея. Здесь слушаем сами через
 * SpeechRecognizer и показываем результат до применения.
 *
 * Микрофон запрашивается только в момент нажатия (см. PosScreen), поэтому
 * приложение не просит разрешение на старте и не выглядит подозрительно.
 */
@Composable
fun VoiceSearchDialog(
    onDismiss: () -> Unit,
    onAccept: (VoiceQuery.Parsed) -> Unit,
) {
    val context = LocalContext.current
    val locale = remember { AppLocale.current(context) }
    val speechLocale = if (locale == AppLocale.RUSSIAN) "ru-RU" else "tg-TJ"

    var voiceState by remember { mutableStateOf<VoiceUiState>(VoiceUiState.Idle) }
    var heard by remember { mutableStateOf("") }
    var secondsLeft by remember { mutableLongStateOf(MAX_SECONDS.toLong()) }

    // Слушаем, пока диалог на экране; при уходе — обязательно освобождаем ресурс.
    DisposableEffect(Unit) {
        val recognizer = createRecognizer(context)
        if (recognizer == null) {
            voiceState = VoiceUiState.Failed(R.string.voice_unavailable)
        } else {
            val listener = object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    voiceState = VoiceUiState.Listening
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    voiceState = VoiceUiState.Failed(
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                            -> R.string.voice_not_heard

                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_no_permission
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                            -> R.string.voice_no_network

                            else -> R.string.voice_failed
                        },
                    )
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (text.isBlank()) {
                        voiceState = VoiceUiState.Failed(R.string.voice_not_heard)
                    } else {
                        heard = text
                        voiceState = VoiceUiState.Heard(text)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (text.isNotBlank()) heard = text
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            }

            runCatching {
                recognizer.setRecognitionListener(listener)
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLocale)
                    putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                }
                recognizer.startListening(intent)
                voiceState = VoiceUiState.Listening
            }.onFailure {
                voiceState = VoiceUiState.Failed(R.string.voice_failed)
            }

        }

        // onDispose — последним выражением всего блока DisposableEffect.
        // Внутри ветки else он не годится: тогда тип блока становится Any
        // (у ветки if — Unit), и компилятор ждёт DisposableEffectResult.
        onDispose {
            if (recognizer != null) {
                runCatching { recognizer.stopListening() }
                runCatching { recognizer.destroy() }
            }
        }
    }

    // Автостоп через 12 секунд: на кассе ждать нельзя.
    LaunchedEffect(voiceState) {
        if (voiceState is VoiceUiState.Listening) {
            secondsLeft = MAX_SECONDS.toLong()
            while (secondsLeft > 0) {
                delay(1_000)
                secondsLeft -= 1
            }
            if (voiceState is VoiceUiState.Listening) {
                voiceState = VoiceUiState.Failed(R.string.voice_not_heard)
            }
        }
    }

    // Ушли из приложения (звонок, переключение) — закрываемся, чтобы не занимать микрофон.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) onDismiss()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val parsed = remember(heard) { VoiceQuery.parse(heard) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Mic, contentDescription = null, tint = BrandGreen)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.voice_title), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val current = voiceState) {
                    VoiceUiState.Idle -> Text(stringResource(R.string.voice_preparing))

                    VoiceUiState.Listening -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = BrandGreen,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.voice_listening, secondsLeft),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    is VoiceUiState.Heard -> {
                        Text(
                            text = stringResource(R.string.voice_heard),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = current.text,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (parsed.isEmpty) {
                            Text(
                                text = stringResource(R.string.voice_only_quantity),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Text(
                                text = if (parsed.quantity > 0) {
                                    stringResource(
                                        R.string.voice_will_search_qty,
                                        parsed.query,
                                        parsed.quantity,
                                    )
                                } else {
                                    stringResource(R.string.voice_will_search, parsed.query)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = BrandGreen,
                            )
                        }
                    }

                    is VoiceUiState.Failed -> Text(
                        text = stringResource(current.messageRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                // Честно: распознавание речи у системного сервиса Google.
                Text(
                    text = stringResource(R.string.voice_privacy_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            val ready = voiceState is VoiceUiState.Heard && !parsed.isEmpty
            Button(
                onClick = { onAccept(parsed) },
                enabled = ready,
            ) { Text(stringResource(R.string.voice_use)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Сколько секунд слушаем без автостопа. */
private const val MAX_SECONDS = 12

/** Мягкий индикатор для кнопки микрофона: круг с иконкой. */
@Composable
fun VoiceMicBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(BrandGreenLight),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Mic,
            contentDescription = null,
            tint = BrandGreen,
            modifier = Modifier.size(13.dp),
        )
    }
}

/**
 * Создать распознаватель. Возвращает null, если сервис недоступен
 * (например, на устройствах без сервисов Google Play).
 */
private fun createRecognizer(context: Context): SpeechRecognizer? {
    if (!SpeechRecognizer.isRecognitionAvailable(context)) return null
    return runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
}

/** Подсказка, если системного распознавания нет вообще. Проверяется до запроса микрофона. */
fun isVoiceSearchAvailable(context: Context): Boolean =
    runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
