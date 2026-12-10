package dev.lily.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.feed.FeedStore
import dev.lily.app.profile.MyProfile
import dev.lily.app.profile.ProfileGender
import java.time.LocalDate

/**
 * 「我的」页顶部：与角色主页同构的个人主页。
 *
 * 头像卡（名字、一句话、动态/收藏/人设三条真实计数）+ 编辑资料 / 我的人设，
 * 下面按动态、收藏、人设三个分类看内容；字段本身仍收在 [MyProfileScreen] 里改。
 */
@Composable
fun MyProfileSection(
    graph: AppGraph,
    onOpen: () -> Unit,
    onOpenPersonas: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val profile by graph.myProfile.state.collectAsStateWithLifecycle()
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val saved by graph.savedPosts.items.collectAsStateWithLifecycle()
    val personas by MyPersonaStore.personas.collectAsStateWithLifecycle()
    val myPosts = remember(posts) {
        posts.filter { it.author == FeedStore.AUTHOR_ME }.sortedByDescending { it.at }
    }
    var tab by remember { mutableStateOf(MeTab.POSTS) }
    val name = profile.nickname.trim().ifBlank { "我的名字" }
    val oneLine = profile.personality.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        .ifBlank { profile.lifestyle.trim().lineSequence().firstOrNull()?.trim().orEmpty() }
        .ifBlank { "点「编辑资料」写一句你自己" }

    LilyCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(Space.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xl),
        ) {
            PortraitAvatar(graph, SizeTokens.avatarProfile, store = graph.myAvatar)
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    color = palette.ink,
                    fontSize = TypeScale.headline.size,
                    lineHeight = TypeScale.headline.line,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    oneLine,
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        HorizontalDivider(color = palette.line)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.lg),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            MeStat("动态", "${myPosts.size}", Modifier.weight(1f))
            MeStat("收藏", "${saved.size}", Modifier.weight(1f))
            MeStat("人设", "${personas.size + 1}", Modifier.weight(1f))
        }
        Row(
            Modifier.fillMaxWidth().padding(start = Space.xl, end = Space.xl, bottom = Space.xl),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            LilySecondaryButton(onClick = onOpen, text = "编辑资料", modifier = Modifier.weight(1f))
            LilySecondaryButton(onClick = onOpenPersonas, text = "我的人设", modifier = Modifier.weight(1f))
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(top = Space.lg),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        MeTab.entries.forEach { item ->
            LilyChip(selected = tab == item, onClick = { tab = item }, label = item.label)
        }
    }

    when (tab) {
        MeTab.POSTS -> {
            if (myPosts.isEmpty()) {
                LilyInlineNotice("还没发过动态。去动态页发一条吧。")
            } else {
                myPosts.take(5).forEach { post ->
                    PostLine(text = post.text, time = meTime(post.at))
                }
            }
        }

        MeTab.SAVED -> {
            if (saved.isEmpty()) {
                LilyInlineNotice("还没收藏过动态。")
            } else {
                saved.take(5).forEach { item ->
                    PostLine(text = item.text, time = meTime(item.at), source = item.authorName)
                }
            }
        }

        MeTab.PERSONAS -> {
            Column(Modifier.fillMaxWidth()) {
                MePersonaLine(name = "日常的我", detail = "主人设 · 就是「我的资料」", onOpen = onOpen)
                personas.forEach { persona ->
                    MePersonaLine(
                        name = persona.name.trim().ifBlank { "未命名人设" },
                        detail = listOf(persona.personality, persona.tone)
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .joinToString(" · ")
                            .ifBlank { "还没写" },
                        onOpen = onOpenPersonas,
                    )
                }
                TextButton(onClick = onOpenPersonas, modifier = Modifier.padding(top = Space.sm)) {
                    Text("管理我的人设")
                }
            }
        }
    }
}

/** 我的主页三个分类：动态 / 收藏 / 人设。 */
private enum class MeTab(val label: String) {
    POSTS("动态"),
    SAVED("收藏"),
    PERSONAS("人设"),
}

@Composable
private fun MeStat(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Column(modifier) {
        Text(
            label,
            color = palette.ink3,
            fontSize = TypeScale.label.size,
            lineHeight = TypeScale.label.line,
        )
        Text(
            value,
            color = palette.ink,
            fontSize = TypeScale.headline.size,
            lineHeight = TypeScale.headline.line,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun PostLine(text: String, time: String, source: String? = null) {
    val palette = LocalLilyPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = Space.lg)) {
        if (source != null) {
            Text(
                source,
                color = palette.ink3,
                fontSize = TypeScale.label.size,
                lineHeight = TypeScale.label.line,
            )
        }
        Text(
            text,
            color = palette.ink,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (source != null) 2.dp else 0.dp),
        )
        Text(
            time,
            color = palette.ink3,
            fontSize = TypeScale.label.size,
            lineHeight = TypeScale.label.line,
            modifier = Modifier.padding(top = Space.xs),
        )
    }
}

@Composable
private fun MePersonaLine(name: String, detail: String, onOpen: () -> Unit) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth().pressClick(pressedScale = 0.99f, onClick = onOpen)
            .padding(vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = palette.ink3,
            modifier = Modifier.size(IconSize.md),
        )
    }
}

/** 动态时间：今天只给时分，更早给月日。 */
private fun meTime(at: Long): String {
    val zoned = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
    return if (zoned.toLocalDate() == LocalDate.now()) {
        "%02d:%02d".format(zoned.hour, zoned.minute)
    } else {
        "${zoned.monthValue} 月 ${zoned.dayOfMonth} 日"
    }
}

/** 我的资料：基本资料、生活、关于你三组都在这里编辑，返回「我的」首页。 */
@Composable
fun MyProfileScreen(graph: AppGraph, onBack: () -> Unit) {
    val profile by graph.myProfile.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<MeEdit?>(null) }
    val today = LocalDate.now()
    val age = profile.ageAt(today)
    val pickAvatar = rememberPortraitPicker(graph, graph.myAvatar)

    LilySubpage("我的资料", onBack) {
        // 头像不藏进列表里：一进来就看见自己，换照片也只点这一下。
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(SizeTokens.avatarStage).clip(CircleShape)
                    .pressClick(pressedScale = 0.94f, onClick = pickAvatar),
            ) {
                PortraitAvatar(graph, SizeTokens.avatarStage, store = graph.myAvatar)
            }
            Text(
                "点一下换照片",
                color = LocalLilyPalette.current.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(top = Space.sm),
            )
        }
        LilySection("基本资料") {
            LilyList {
                LilyRow("昵称", value = profile.nickname.trim().takeIf { it.isNotEmpty() }, onClick = { editing = MeEdit.Nickname })
                LilyRow("性别", value = profile.gender.takeIf { it != ProfileGender.UNSET }?.label, onClick = { editing = MeEdit.Gender })
                LilyRow("生日", value = profile.birthday.trim().takeIf { it.isNotEmpty() }, onClick = { editing = MeEdit.Birthday })
                if (profile.hasBirthday) {
                    LilyRow("年龄", value = age?.let { "$it 岁" }, showChevron = false)
                } else {
                    LilyRow("年龄", value = age?.let { "$it 岁" }, onClick = { editing = MeEdit.Age })
                }
                LilyRow("家乡", value = profile.hometown.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.HOMETOWN) })
                LilyRow("常驻城市", value = profile.city.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.CITY) })
            }
        }
        LilySection("生活") {
            LilyList {
                LilyRow("学历", value = profile.education.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.EDUCATION) })
                LilyRow("宠物", value = profile.pets.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.PETS) })
                LilyRow("感情状态", value = profile.relationship.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.RELATIONSHIP) })
                LilyRow("生活偏好", value = profile.lifestyle.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.LIFESTYLE) })
            }
        }
        LilySection("关于你") {
            LilyList {
                LilyRow("外貌特征", value = profile.appearance.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.APPEARANCE) })
                LilyRow("性格设定", value = profile.personality.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.PERSONALITY) })
                LilyRow("语气设定", value = profile.tone.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.TONE) })
                LilyRow("经历补充", value = profile.background.takeIf { it.isNotBlank() }, onClick = { editing = MeEdit.text(MeTextField.BACKGROUND) })
            }
        }
        Spacer(Modifier.height(Space.xxl))
    }

    editing?.let { target ->
        MeEditDialog(
            target = target,
            profile = profile,
            today = today,
            onDismiss = { editing = null },
            onSave = { next ->
                graph.myProfile.save(next)
                editing = null
            },
        )
    }
}

private sealed interface MeEdit {
    data object Nickname : MeEdit
    data object Gender : MeEdit
    data object Birthday : MeEdit
    data object Age : MeEdit
    data class Text(val field: MeTextField) : MeEdit

    companion object {
        fun text(field: MeTextField): MeEdit = Text(field)
    }
}

private enum class MeTextField(
    val label: String,
    val hint: String,
    val multiline: Boolean = false,
    val maxLength: Int = 120,
) {
    HOMETOWN("家乡", "比如：杭州"),
    CITY("常驻城市", "现在住哪儿"),
    EDUCATION("学历", "比如：本科 / 在读研究生"),
    PETS("宠物", "比如：一只叫团子的猫"),
    RELATIONSHIP("感情状态", "比如：单身 / 有伴侣"),
    APPEARANCE("外貌特征", "一两句就够，比如：短发、戴眼镜", multiline = true),
    PERSONALITY("性格设定", "比如：慢热、爱开玩笑、怕麻烦别人", multiline = true),
    TONE("语气设定", "你喜欢的说话方式，角色仍会保留自己的口吻", multiline = true),
    LIFESTYLE("生活偏好", "作息、饮食、喜欢的东西", multiline = true),
    BACKGROUND("经历补充", "想让角色记住的事", multiline = true, maxLength = 300),
}

private fun MyProfile.valueOf(field: MeTextField): String = when (field) {
    MeTextField.HOMETOWN -> hometown
    MeTextField.CITY -> city
    MeTextField.EDUCATION -> education
    MeTextField.PETS -> pets
    MeTextField.RELATIONSHIP -> relationship
    MeTextField.APPEARANCE -> appearance
    MeTextField.PERSONALITY -> personality
    MeTextField.TONE -> tone
    MeTextField.LIFESTYLE -> lifestyle
    MeTextField.BACKGROUND -> background
}

private fun MyProfile.with(field: MeTextField, value: String): MyProfile = when (field) {
    MeTextField.HOMETOWN -> copy(hometown = value)
    MeTextField.CITY -> copy(city = value)
    MeTextField.EDUCATION -> copy(education = value)
    MeTextField.PETS -> copy(pets = value)
    MeTextField.RELATIONSHIP -> copy(relationship = value)
    MeTextField.APPEARANCE -> copy(appearance = value)
    MeTextField.PERSONALITY -> copy(personality = value)
    MeTextField.TONE -> copy(tone = value)
    MeTextField.LIFESTYLE -> copy(lifestyle = value)
    MeTextField.BACKGROUND -> copy(background = value)
}

@Composable
private fun MeEditDialog(
    target: MeEdit,
    profile: MyProfile,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSave: (MyProfile) -> Unit,
) {
    when (target) {
        MeEdit.Nickname -> ProfileTextEditDialog(
            title = "昵称",
            initial = profile.nickname,
            hint = "希望在聊天中怎么称呼你",
            maxLength = 12,
            onDismiss = onDismiss,
            onConfirm = { onSave(profile.copy(nickname = it)) },
        )
        MeEdit.Birthday -> ProfileTextEditDialog(
            title = "生日",
            initial = profile.birthday,
            hint = "1998-03-05；留空就用固定年龄",
            maxLength = 10,
            onDismiss = onDismiss,
            validate = { raw ->
                if (raw.isBlank()) {
                    null
                } else {
                    val date = runCatching { LocalDate.parse(raw.trim()) }.getOrNull()
                    if (date == null || date.year !in MyProfile.BIRTH_YEAR_RANGE || date.isAfter(today)) {
                        "按 1998-03-05 填，或留空用固定年龄"
                    } else {
                        null
                    }
                }
            },
            onConfirm = { onSave(profile.copy(birthday = it)) },
        )
        MeEdit.Age -> ProfileTextEditDialog(
            title = "年龄",
            initial = profile.fixedAge?.toString().orEmpty(),
            hint = "没填生日时使用",
            maxLength = 3,
            keyboardType = KeyboardType.Number,
            onDismiss = onDismiss,
            validate = { raw ->
                if (raw.isBlank()) {
                    null
                } else {
                    val value = raw.toIntOrNull()
                    if (value == null || value !in MyProfile.AGE_RANGE) "填 0–130 之间的数字" else null
                }
            },
            onConfirm = { raw ->
                onSave(profile.copy(fixedAge = raw.toIntOrNull()))
            },
        )
        MeEdit.Gender -> ProfileGenderEditDialog(
            initial = profile.gender,
            options = ProfileGender.entries,
            label = { it.label },
            onDismiss = onDismiss,
            onConfirm = { onSave(profile.copy(gender = it)) },
        )
        is MeEdit.Text -> ProfileTextEditDialog(
            title = target.field.label,
            initial = profile.valueOf(target.field),
            hint = target.field.hint,
            maxLength = target.field.maxLength,
            multiline = target.field.multiline,
            onDismiss = onDismiss,
            onConfirm = { onSave(profile.with(target.field, it)) },
        )
    }
}

/** 文本编辑统一弹层：单行/多行、长度限制、可选校验；保存前 trim。 */
@Composable
internal fun ProfileTextEditDialog(
    title: String,
    initial: String,
    hint: String,
    maxLength: Int,
    multiline: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    validate: (String) -> String? = { null },
) {
    LilyInputDialog(
        title = title,
        initial = initial,
        hint = hint,
        maxLength = maxLength,
        multiline = multiline,
        keyboardType = keyboardType,
        validate = validate,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

@Composable
internal fun <T> ProfileGenderEditDialog(
    initial: T,
    options: List<T>,
    label: (T) -> String,
    onDismiss: () -> Unit,
    onConfirm: (T) -> Unit,
) {
    var choice by remember { mutableStateOf(initial) }
    LilyDialogFrame(
        title = "性别",
        onDismiss = onDismiss,
        confirm = {
            TextButton(onClick = { onConfirm(choice) }) { Text("保存") }
        },
        dismiss = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            options.forEach { gender ->
                FilterChip(
                    selected = choice == gender,
                    onClick = { choice = gender },
                    label = { Text(label(gender)) },
                )
            }
        }
    }
}
