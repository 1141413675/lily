package dev.lily.app.voice

import dev.lily.app.session.noteImageSendReceipt
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.lily.app.R
import dev.lily.app.chat.Emoji
import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.persona.PersonaPrompt
import dev.lily.app.relationship.RelationshipStore
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.settings.AsrSettings
import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.session.AgentSession
import dev.lily.app.session.CallOutcome
import dev.lily.app.session.ChatItem
import dev.lily.app.text.TextPolicy
import dev.lily.app.vision.StillFrameSource
import dev.lily.app.vision.VisionDescriber
import dev.lily.app.vision.VisionWatcher
import dev.lily.app.vision.WatchResult
import dev.lily.api.ModelRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.ZoneId
import kotlin.random.Random

/** 通话里人物化的文本：看画面的人设、未接与开场。 */
internal fun CallController.visionPersona(): String {
    val current = settings()
    return PersonaPrompt.section(
        current.persona,
        current.emojiStyle,
        fallbackName = context.getString(R.string.app_name),
        replyMode = current.replyMode,
        life = current.life,
        // 中性档在人格段就压掉亲近/更亲密，看画面时也别冒出亲昵称呼。
        neutralTone = current.relation.neutralTone,
    )
}

internal fun CallController.missText(mood: AgentMood): String = when (mood) {
    AgentMood.BUSY -> "刚才在忙别的事，没接到。你可以再打一次，或者直接在这里说。"
    AgentMood.LOW -> "刚才没什么精神，没接到。现在可以聊。"
    else -> "刚才没接到你的电话，你可以再打一次。"
}

internal fun CallController.openingLine(mood: AgentMood): String = when {
    MoodInference.lateNight(clock(), zone) -> "这个点还没睡呀。"
    mood == AgentMood.ENTHUSIASTIC -> "来了，正好想听你说。"
    mood == AgentMood.LOW -> "在的，慢慢说。"
    mood == AgentMood.BUSY -> "刚忙完，现在可以说了。"
    else -> "嗯，我在。"
}
