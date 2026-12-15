package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.LilyApp
import dev.lily.app.profile.MyProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** 一份辅人设：只描述「这时候的我」是谁、想让角色怎么叫我。 */
data class MyPersona(
    val id: String,
    val name: String,
    /** 让角色怎么称呼你。 */
    val address: String,
    val personality: String,
    val tone: String,
)

/**
 * 我的人设：**只做进程内内存态**，不接 Persistence、不写文件，重启后回到默认两份。
 *
 * 主人设不在这里存——它就是「我的资料」那一页（[MyProfile]），这里只按会话记「当前用哪一份」，
 * 缺省即主人设。删除一份辅人设时，指向它的会话一起回到主人设。
 */
object MyPersonaStore {

    private val _personas = MutableStateFlow(defaults())
    val personas: StateFlow<List<MyPersona>> = _personas.asStateFlow()

    /** 会话 id → 辅人设 id；没有这个键就是用主人设。 */
    private val _selections = MutableStateFlow<Map<String, String>>(emptyMap())
    val selections: StateFlow<Map<String, String>> = _selections.asStateFlow()

    private fun defaults(): List<MyPersona> = listOf(
        MyPersona(
            id = "work",
            name = "工作里的我",
            address = "你",
            personality = "话少，只说重点",
            tone = "短句，不用感叹号",
        ),
        MyPersona(
            id = "night",
            name = "深夜的我",
            address = "你",
            personality = "会撒娇，想被哄",
            tone = "",
        ),
    )

    fun get(id: String?): MyPersona? = id?.let { target -> _personas.value.firstOrNull { it.id == target } }

    /** 新建一份空白的辅人设，返回它的 id。 */
    fun create(): String {
        val id = UUID.randomUUID().toString()
        _personas.value = _personas.value + MyPersona(id = id, name = "", address = "", personality = "", tone = "")
        return id
    }

    fun update(id: String, transform: (MyPersona) -> MyPersona) {
        _personas.value = _personas.value.map { if (it.id == id) transform(it) else it }
    }

    fun delete(id: String) {
        _personas.value = _personas.value.filterNot { it.id == id }
        _selections.value = _selections.value.filterValues { it != id }
    }

    /** 这个会话当前用哪一份辅人设；null 是主人设。 */
    fun selectedFor(conversationId: String): String? = _selections.value[conversationId]

    /** 只影响这个角色之后的对话；传 null 回到主人设。 */
    fun select(conversationId: String, personaId: String?) {
        _selections.value = if (personaId == null) {
            _selections.value - conversationId
        } else {
            _selections.value + (conversationId to personaId)
        }
    }
}

/** 我的人设：主人设一行只读，辅人设可新建、编辑、删除。 */
@Composable
fun MyPersonasScreen(graph: AppGraph, onBack: () -> Unit, onOpenEdit: (String?) -> Unit) {
    val profile by graph.myProfile.state.collectAsStateWithLifecycle()
    val personas by MyPersonaStore.personas.collectAsStateWithLifecycle()

    LilySubpage(
        title = "我的人设",
        onBack = onBack,
        action = {
            LilyIconButton(
                icon = Icons.Outlined.Add,
                contentDescription = "新建辅人设",
                onClick = { onOpenEdit(null) },
                tone = IconButtonTone.GHOST,
            )
        },
    ) {
        LilySection("主人设") {
            LilyList {
                LilyRow(
                    title = profile.nickname.trim().ifBlank { "还没填昵称" },
                    subtitle = profile.oneLine(),
                    showChevron = false,
                    trailing = { PersonaTag("主人设") },
                )
            }
        }
        LilySection("辅人设 ${personas.size} 个") {
            LilyList {
                personas.forEach { persona ->
                    LilyRow(
                        title = persona.name.trim().ifBlank { "还没起名" },
                        subtitle = persona.personality.trim().ifBlank { "还没写性格" },
                        onClick = { onOpenEdit(persona.id) },
                        trailing = { PersonaTag("辅人设") },
                    )
                }
            }
        }
        PersonaNote("主人设是「我的资料」那一页。辅人设改了不会影响主人设。")
        Spacer(Modifier.height(Space.group))
    }
}

/** 辅人设 · 编辑：四项输入，改完即存；删除走二次确认。 */
@Composable
fun MyPersonaEditScreen(personaId: String?, onBack: () -> Unit) {
    val personas by MyPersonaStore.personas.collectAsStateWithLifecycle()
    var id by remember(personaId) { mutableStateOf(personaId) }
    val persona = personas.firstOrNull { it.id == id }
    var confirmDelete by remember { mutableStateOf(false) }

    val edit: ((MyPersona) -> MyPersona) -> Unit = { transform ->
        val target = id ?: MyPersonaStore.create().also { id = it }
        MyPersonaStore.update(target, transform)
    }

    LilySubpage(
        title = persona?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "新建辅人设",
        onBack = onBack,
        action = {
            if (persona != null) {
                LilyIconButton(
                    icon = Icons.Outlined.Delete,
                    contentDescription = "删除人设",
                    onClick = { confirmDelete = true },
                    tone = IconButtonTone.GHOST,
                )
            }
        },
    ) {
        LilySection {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                LilyTextField(
                    value = persona?.name.orEmpty(),
                    onValueChange = { text -> edit { it.copy(name = text) } },
                    label = { Text(stringResource(R.string.ui_auto_1be7ae4fc2)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LilyTextField(
                    value = persona?.address.orEmpty(),
                    onValueChange = { text -> edit { it.copy(address = text) } },
                    label = { Text(stringResource(R.string.ui_auto_e7ac991f82)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LilyTextField(
                    value = persona?.personality.orEmpty(),
                    onValueChange = { text -> edit { it.copy(personality = text) } },
                    label = { Text(stringResource(R.string.ui_auto_492e0da986)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                LilyTextField(
                    value = persona?.tone.orEmpty(),
                    onValueChange = { text -> edit { it.copy(tone = text) } },
                    label = { Text(stringResource(R.string.ui_auto_08208349b7)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        PersonaNote("人设只影响角色怎么理解你、怎么称呼你，不改角色自己的说话方式。")
        Spacer(Modifier.height(Space.group))
    }

    if (confirmDelete && persona != null) {
        ConfirmDangerDialog(
            title = "删除「${persona.name.trim().ifBlank { "这份辅人设" }}」",
            text = "删了就找不回来了，用到它的角色会回到主人设。",
            confirmLabel = "删除",
            onConfirm = {
                confirmDelete = false
                MyPersonaStore.delete(persona.id)
                onBack()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** 切换人设弹层：单选，只影响这个角色之后的对话。 */
@Composable
fun MyPersonaPickSheet(conversationId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val profileFlow = remember(context) {
        (context.applicationContext as? LilyApp)?.graph?.myProfile?.state ?: MutableStateFlow(MyProfile())
    }
    val profile by profileFlow.collectAsStateWithLifecycle()
    val personas by MyPersonaStore.personas.collectAsStateWithLifecycle()
    val selections by MyPersonaStore.selections.collectAsStateWithLifecycle()
    val selected = selections[conversationId]

    LilySheet(onDismiss = onDismiss, title = "我的人设") {
        LilyList {
            LilyRow(
                title = profile.nickname.trim().ifBlank { "还没填昵称" },
                subtitle = profile.oneLine(),
                showChevron = false,
                onClick = {
                    MyPersonaStore.select(conversationId, null)
                    onDismiss()
                },
                trailing = {
                    PersonaTag("主人设")
                    PersonaCheck(checked = selected == null)
                },
            )
            personas.forEach { persona ->
                LilyRow(
                    title = persona.name.trim().ifBlank { "还没起名" },
                    subtitle = persona.personality.trim().ifBlank { "还没写性格" },
                    showChevron = false,
                    onClick = {
                        MyPersonaStore.select(conversationId, persona.id)
                        onDismiss()
                    },
                    trailing = {
                        PersonaTag("辅人设")
                        PersonaCheck(checked = selected == persona.id)
                    },
                )
            }
        }
    }
}

/** 人设标签：surface2 底、ink2 字、11sp / 16 行高、左右 6dp、pill 圆角。 */
@Composable
private fun PersonaTag(text: String) {
    val palette = LocalLilyPalette.current
    Text(
        text,
        color = palette.ink2,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        modifier = Modifier
            .clip(CircleShape)
            .background(palette.surface2)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** 单选打勾：22dp 的圆，选中反色实心。 */
@Composable
private fun PersonaCheck(checked: Boolean) {
    val palette = LocalLilyPalette.current
    Box(
        Modifier
            .size(22.dp)
            .clip(CircleShape)
            .then(
                if (checked) {
                    Modifier.background(palette.accent)
                } else {
                    Modifier.border(SizeTokens.hairline, palette.line2, CircleShape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = "当前在用",
                tint = palette.accentInk,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** 页脚一句说明：caption、ink3。 */
@Composable
private fun PersonaNote(text: String) {
    val palette = LocalLilyPalette.current
    Text(
        text,
        color = palette.ink3,
        fontSize = TypeScale.caption.size,
        lineHeight = TypeScale.caption.line,
        modifier = Modifier.padding(horizontal = Space.page, vertical = Space.xl),
    )
}

/** 主人设的一句摘要：优先性格，其次语气。 */
private fun MyProfile.oneLine(): String =
    personality.trim().ifBlank { tone.trim() }.ifBlank { "还没写性格" }
