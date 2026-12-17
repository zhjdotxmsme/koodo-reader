package com.koodoreader.reader.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.koodoreader.feature.tts.DataStoreTtsConfigStore
import com.koodoreader.feature.tts.EngineEnumerator
import com.koodoreader.feature.tts.TtsConfig
import com.koodoreader.feature.tts.TtsConfigRepository
import com.koodoreader.feature.tts.TtsCredentialKeys
import com.koodoreader.feature.tts.TtsCredentials
import com.koodoreader.feature.tts.TtsEngineKind
import com.koodoreader.feature.tts.TtsEngineOption
import com.koodoreader.feature.tts.TtsHostRuntime
import com.koodoreader.feature.tts.TtsSynthesisEngineId
import com.koodoreader.feature.tts.TtsVoiceCatalog
import kotlinx.coroutines.launch

/**
 * Settings → Text to speech (settings page 2026-09-29 spec §3.6).
 *
 * Speaks through the platform TTS engine; the three sliders bind to
 * [TtsConfig] (voiceSpeed / pitch / volume) and persist through
 * [TtsConfigRepository] → the DataStore adapter (the SAME store the reader's
 * TTS service reads — one fact source).
 *
 * The "Voice" section lists what [TtsVoiceCatalog.pickerEntries] produces from
 * [EngineEnumerator]: the system synthesizer + every installed Android TTS
 * engine + the 15 desktop plugin keys (greyed out, config-compat). Tapping a row
 * persists both [TtsConfig.voiceEngine] and [TtsConfig.enginePackage] so the
 * foreground service and the lock-screen card bind to the same engine after a
 * restart (P6 card follow-up wiring).
 *
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TtsSettingsRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember {
        TtsConfigRepository(DataStoreTtsConfigStore.from(context.applicationContext))
    }
    val scope = rememberCoroutineScope()

    var rate by remember { mutableFloatStateOf(TtsConfig.DEFAULT.voiceSpeed) }
    var pitch by remember { mutableFloatStateOf(TtsConfig.DEFAULT.pitch) }
    var volume by remember { mutableFloatStateOf(TtsConfig.DEFAULT.volume) }

    var loaded by remember { mutableStateOf(false) }
    var currentEngine by remember { mutableStateOf("") }
    var currentEnginePackage by remember { mutableStateOf("") }
    var voiceEntries by remember { mutableStateOf<List<TtsEngineOption>>(emptyList()) }
    var voiceEntriesLoaded by remember { mutableStateOf(false) }

    // Cloud synthesis (P1-3): engine selection, voice pool and credentials.
    val credentials = remember { TtsHostRuntime.credentialStore }
    var synthesisEngine by remember { mutableStateOf(TtsSynthesisEngineId.SYSTEM.wireValue) }
    var cloudVoiceName by remember { mutableStateOf("") }
    var voicePool by remember { mutableStateOf("") }
    var multiRole by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf("") }
    var endpoint by remember { mutableStateOf("") }
    var region by remember { mutableStateOf("") }
    var appId by remember { mutableStateOf("") }
    var secretKey by remember { mutableStateOf("") }
    var credentialsSaved by remember { mutableStateOf(false) }

    fun loadCredentialFields(id: TtsSynthesisEngineId) {
        val store = credentials
        val loadedCredentials = store?.let { TtsCredentialKeys.load(it, id) }
        apiKey = loadedCredentials?.apiKey.orEmpty()
        endpoint = loadedCredentials?.endpoint.orEmpty()
        region = loadedCredentials?.region.orEmpty()
        appId = store?.let { TtsCredentialKeys.loadExtra(it, id, "appId") }.orEmpty()
        secretKey = store?.let { TtsCredentialKeys.loadExtra(it, id, "secretKey") }.orEmpty()
        credentialsSaved = false
    }

    LaunchedEffect(repository) {
        val config = repository.current()
        rate = config.voiceSpeed
        pitch = config.pitch
        volume = config.volume
        currentEngine = config.voiceEngine
        currentEnginePackage = config.enginePackage
        synthesisEngine = config.synthesisEngine
        cloudVoiceName = config.voiceName
        voicePool = config.voicePool.joinToString(", ")
        multiRole = config.multiRole
        loadCredentialFields(TtsSynthesisEngineId.fromWire(config.synthesisEngine))
        loaded = true
    }

    LaunchedEffect(Unit) {
        // PackageManager.queryIntentActivities is synchronous and fast, but the
        // helper is allowed to touch I/O — keep it off the UI thread so a slow
        // package manager (rare vendor forks) can't jank the slider.
        val installed = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                EngineEnumerator(context.applicationContext).engines()
            }
        } catch (_: Exception) {
            emptyList()
        }
        voiceEntries = TtsVoiceCatalog.pickerEntries(installed)
        voiceEntriesLoaded = true
    }

    fun persistSliders() {
        // Three-sliders only; voice / engine / locale keep their current value.
        // `scope` cancels with the route (same as `selectEngine` below).
        scope.launch {
            repository.update { current ->
                current.copy(voiceSpeed = rate, pitch = pitch, volume = volume)
            }
        }
    }

    fun resetAll() {
        scope.launch {
            val reset = repository.reset()
            rate = reset.voiceSpeed
            pitch = reset.pitch
            volume = reset.volume
            currentEngine = reset.voiceEngine
            currentEnginePackage = reset.enginePackage
        }
    }

    fun selectEngine(option: TtsEngineOption) {
        // Desktop plugin keys are persisted unchanged so a config carried over
        // from the desktop app resolves back to the same key (catalog says so
        // explicitly) — `ForegroundTtsService` falls back to the system
        // synthesizer instead of failing. Voice picker uses
        // `rememberCoroutineScope()` so cancellation tracks the route's
        // recomposition.
        scope.launch {
            repository.update { stored ->
                stored.copy(
                    voiceEngine = option.engine,
                    enginePackage = if (option.kind == TtsEngineKind.ANDROID_ENGINE) option.packageName else "",
                    voiceName = "",
                    voiceLocale = "",
                )
            }
            currentEngine = option.engine
            currentEnginePackage = if (option.kind == TtsEngineKind.ANDROID_ENGINE) option.packageName else ""
        }
    }

    fun selectSynthesisEngine(id: TtsSynthesisEngineId) {
        synthesisEngine = id.wireValue
        loadCredentialFields(id)
        scope.launch { repository.update { it.copy(synthesisEngine = id.wireValue) } }
    }

    /** Persists the cloud settings and the per-engine credentials. */
    fun saveCloud() {
        scope.launch {
            val id = TtsSynthesisEngineId.fromWire(synthesisEngine)
            repository.update { current ->
                current.copy(
                    synthesisEngine = synthesisEngine,
                    voiceName = cloudVoiceName.trim(),
                    voicePool = voicePool.split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() },
                    multiRole = multiRole,
                )
            }
            credentials?.let { store ->
                TtsCredentialKeys.save(
                    store,
                    id,
                    TtsCredentials(
                        apiKey = apiKey.trim(),
                        endpoint = endpoint.trim(),
                        region = region.trim(),
                        extra = mapOf(
                            "appId" to appId.trim(),
                            "secretKey" to secretKey.trim(),
                        ),
                    ),
                )
            }
            credentialsSaved = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("Text to speech")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("Back"))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            if (!loaded) {
                Text(t("Loading"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }

            Text(
                text = "${t("Speed")} · ${formatRate(rate)}",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = rate,
                onValueChange = { rate = it },
                onValueChangeFinished = { persistSliders() },
                valueRange = 0.5f..2.0f,
                steps = 5,
            )

            Spacer(Modifier.height(8.dp))
            Text(
                text = "${t("Pitch")} · ${pitch.toString()}",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = pitch,
                onValueChange = { pitch = it },
                onValueChangeFinished = { persistSliders() },
                valueRange = 0.5f..2.0f,
                steps = 5,
            )

            Spacer(Modifier.height(8.dp))
            Text(
                text = "${t("Volume")} · ${(volume * 100).toInt()}%",
                style = MaterialTheme.typography.titleMedium,
            )
            Slider(
                value = volume,
                onValueChange = { volume = it },
                onValueChangeFinished = { persistSliders() },
                valueRange = 0f..1f,
                steps = 9,
            )

            Spacer(Modifier.height(16.dp))
            TextButton(onClick = { resetAll() }) { Text(t("Reset")) }

            Spacer(Modifier.height(8.dp))
            VoicePickerSection(
                entries = voiceEntries,
                loaded = voiceEntriesLoaded,
                currentEngine = currentEngine,
                currentEnginePackage = currentEnginePackage,
                onSelect = { selectEngine(it) },
            )

            Spacer(Modifier.height(16.dp))
            CloudSynthesisSection(
                synthesisEngine = synthesisEngine,
                onEngineSelect = { selectSynthesisEngine(it) },
                voiceName = cloudVoiceName,
                onVoiceNameChange = { cloudVoiceName = it },
                voicePool = voicePool,
                onVoicePoolChange = { voicePool = it },
                multiRole = multiRole,
                onMultiRoleChange = { multiRole = it },
                apiKey = apiKey,
                onApiKeyChange = { apiKey = it },
                endpoint = endpoint,
                onEndpointChange = { endpoint = it },
                region = region,
                onRegionChange = { region = it },
                appId = appId,
                onAppIdChange = { appId = it },
                secretKey = secretKey,
                onSecretKeyChange = { secretKey = it },
                saved = credentialsSaved,
                onSave = { saveCloud() },
            )
        }
    }
}

/**
 * "Voice" / "Engine" picker — lists what [TtsVoiceCatalog.pickerEntries]
 * produced, with the currently stored row pre-selected.
 *
 * Material 3 Row + RadioButton pattern, matching the rest of the settings
 * routes (see ADR-004). Unavailable (desktop plugin) rows show greyed label
 * instead of the package subtitle; the click still persists so a restored
 * desktop config survives round-trip.
 */
@Composable
private fun VoicePickerSection(
    entries: List<TtsEngineOption>,
    loaded: Boolean,
    currentEngine: String,
    currentEnginePackage: String,
    onSelect: (TtsEngineOption) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = t("Voice"),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        when {
            !loaded -> Text(
                text = t("Loading"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            entries.isEmpty() -> Text(
                text = t("No engines available"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> entries.forEach { option ->
                VoicePickerRow(
                    option = option,
                    selected = optionMatches(option, currentEngine, currentEnginePackage),
                    onSelect = onSelect,
                )
            }
        }
    }
}

/**
 * A picker row. Tap area covers the whole row; uses [Modifier.selectable] so
 * TalkBack announces the radio semantics.
 */
@Composable
private fun VoicePickerRow(
    option: TtsEngineOption,
    selected: Boolean,
    onSelect: (TtsEngineOption) -> Unit,
) {
    val labelColor = if (option.available) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val subtitle = when (option.kind) {
        TtsEngineKind.SYSTEM -> t("Platform synthesizer")
        TtsEngineKind.ANDROID_ENGINE -> option.packageName
        TtsEngineKind.DESKTOP_VOICE_PLUGIN -> when {
            option.localeHint == "*" -> t("Desktop only")
            else -> "${t("Desktop only")} · ${option.localeHint}"
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = { onSelect(option) },
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = option.label,
                style = MaterialTheme.typography.bodyLarge,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Matches a stored config back to its picker row (engine + package for Android engines). */
private fun optionMatches(
    option: TtsEngineOption,
    currentEngine: String,
    currentEnginePackage: String,
): Boolean = when (option.kind) {
    TtsEngineKind.SYSTEM -> currentEngine.isBlank() || currentEngine == option.engine
    TtsEngineKind.ANDROID_ENGINE -> currentEngine == option.engine ||
        (currentEnginePackage.isNotBlank() && currentEnginePackage == option.packageName)
    TtsEngineKind.DESKTOP_VOICE_PLUGIN -> currentEngine == option.engine
}

/** `1.25x` style label for the rate value. */
private fun formatRate(value: Float): String =
    if (value == value.toInt().toFloat()) "${value.toInt()}x" else "${value}x"

/**
 * Cloud synthesis settings: the synthesis engine, its credentials and the
 * multi-role voice pool. Credentials go to the encrypted store
 * ([TtsHostRuntime.credentialStore]), never to the plain config.
 */
@Composable
private fun CloudSynthesisSection(
    synthesisEngine: String,
    onEngineSelect: (TtsSynthesisEngineId) -> Unit,
    voiceName: String,
    onVoiceNameChange: (String) -> Unit,
    voicePool: String,
    onVoicePoolChange: (String) -> Unit,
    multiRole: Boolean,
    onMultiRoleChange: (Boolean) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    endpoint: String,
    onEndpointChange: (String) -> Unit,
    region: String,
    onRegionChange: (String) -> Unit,
    appId: String,
    onAppIdChange: (String) -> Unit,
    secretKey: String,
    onSecretKeyChange: (String) -> Unit,
    saved: Boolean,
    onSave: () -> Unit,
) {
    val engine = TtsSynthesisEngineId.fromWire(synthesisEngine)
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t("Cloud synthesis"), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        TtsSynthesisEngineId.entries.forEach { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = engine == option,
                        role = Role.RadioButton,
                        onClick = { onEngineSelect(option) },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = engine == option, onClick = null)
                Text(option.displayName, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (engine == TtsSynthesisEngineId.SYSTEM) return@Column

        CredentialField(t("Voice ID"), voiceName, onVoiceNameChange)
        CredentialField(t("API key"), apiKey, onApiKeyChange, password = true)
        CredentialField(t("Endpoint"), endpoint, onEndpointChange)
        CredentialField(t("Region"), region, onRegionChange)
        if (engine == TtsSynthesisEngineId.VOLCENGINE) {
            CredentialField(t("App ID"), appId, onAppIdChange)
        }
        if (engine == TtsSynthesisEngineId.POLLY) {
            CredentialField(t("Secret key"), secretKey, onSecretKeyChange, password = true)
        }
        CredentialField(t("Voice pool (comma separated)"), voicePool, onVoicePoolChange)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = multiRole, onCheckedChange = onMultiRoleChange)
            Text(t("Multi-role voices"), style = MaterialTheme.typography.bodyLarge)
        }
        TextButton(onClick = onSave) {
            Text(if (saved) "✓ ${t("Save")}" else t("Save"))
        }
    }
}

/** One labelled text field; [password] masks keys. */
@Composable
private fun CredentialField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    )
}
