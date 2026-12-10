package dev.lily.app.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class AvatarCapabilities(
    val idle: Boolean = true,
    val walk: Boolean = true,
    val sit: Boolean = true,
    val cheer: Boolean = true,
    val naturalStand: Boolean = false,
) {
    val customMovementOnly: Boolean get() = naturalStand && !walk
}

data class HomeRoomUiState(
    val loading: Boolean = true,
    val room: HomeRoom? = null,
    val selectedInstanceId: String? = null,
    val characterSelected: Boolean = false,
    val editMode: Boolean = true,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val walking: Boolean = false,
    val importingAvatar: Boolean = false,
    val waitingForAvatarScene: Boolean = false,
    val exportingAvatar: Boolean = false,
    val pendingAvatar: VrmAvatarReference? = null,
    val previewAvatar: VrmAvatarReference? = null,
    val avatarCapabilities: AvatarCapabilities? = null,
    val avatarWarning: String? = null,
    val reactionToken: Int = 0,
    val error: String? = null,
    val sceneError: Boolean = false,
) {
    val avatarBusy: Boolean get() = importingAvatar || waitingForAvatarScene || exportingAvatar
    val canSave: Boolean get() = room != null && !saving && !walking && !avatarBusy && !saved
}

/** 房间页面的唯一动作入口；所有布局变更先经过 Kotlin 规则校验。 */
class HomeRoomViewModel(
    private val roleId: String,
    private val store: HomeRoomStore,
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope? = null,
    private val avatarStore: VrmAvatarStore = store.avatarStore,
    private val persistRoom: suspend (roleId: String, expectedRevision: Long, room: HomeRoom) -> Boolean =
        { role, expected, room -> withContext(ioDispatcher) { store.save(role, expected, room) } },
) : ViewModel() {
    private val workScope: CoroutineScope get() = scope ?: viewModelScope
    private val _state = MutableStateFlow(HomeRoomUiState())
    val state: StateFlow<HomeRoomUiState> = _state.asStateFlow()
    private var savedRevision: Long? = null
    private var walkJob: Job? = null
    private var pendingSeatId: String? = null
    private var pendingSeatAnchor: Pair<Float, Float>? = null
    private var avatarRequest = 0L
    private var pendingSnapshot: HomeCharacter? = null
    private var pendingHash: String? = null
    private var activeAvatarHash: String? = null
    private var characterGeneration = 0L
    private val retainedAvatarHashes = HashSet<String>()
    // 已从当前编辑移除、但尚未成功保存/放弃的旧引用仍需在本会话保留 pin。
    private val explicitlyRetainedHashes = HashSet<String>()
    private val removedAvatarHashes = HashSet<String>()
    private val failedPendingHashes = HashSet<String>()
    private val pinToken = "$roleId-${UUID.randomUUID()}"
    private val stepDelayMs = 260L

    init {
        workScope.launch {
            _state.collect { state ->
                val wanted = buildSet {
                    state.room?.character?.avatar?.sha256?.let(::add)
                    state.previewAvatar?.sha256?.let(::add)
                } + explicitlyRetainedHashes
                for (hash in retainedAvatarHashes - wanted) {
                    avatarStore.unpin(roleId, hash, pinToken)
                    retainedAvatarHashes.remove(hash)
                }
                for (hash in wanted - retainedAvatarHashes) {
                    avatarStore.pin(roleId, hash, pinToken)
                    retainedAvatarHashes.add(hash)
                }
                activeAvatarHash = state.room?.character?.avatar?.sha256
            }
        }
    }

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        workScope.launch {
            val result = withContext(ioDispatcher) { store.load(roleId) }
            when (result) {
                is HomeRoomLoadResult.Loaded -> {
                    savedRevision = result.room.revision
                    _state.update {
                        it.copy(
                            loading = false,
                            room = result.room,
                            error = null,
                            saved = result.fromDisk,
                            avatarWarning = result.avatarWarning,
                        )
                    }
                }
                is HomeRoomLoadResult.Invalid -> _state.update {
                    it.copy(loading = false, room = null, error = result.reason)
                }
            }
        }
    }

    fun select(instanceId: String?) {
        _state.update { it.copy(selectedInstanceId = instanceId, characterSelected = false) }
    }

    fun selectCharacter() {
        if (_state.value.room?.character == null) {
            moveInCharacter()
            return
        }
        _state.update { it.copy(selectedInstanceId = null, characterSelected = true) }
    }

    fun moveInCharacter() {
        if (_state.value.saving || _state.value.walking || _state.value.avatarBusy) return
        val room = _state.value.room ?: return
        if (room.character != null) return
        // 方寸小屋风格：在房间中心附近找第一个不碰撞的位置
        val center = HomeRoomRules.ROOM_WIDTH / 2f to HomeRoomRules.ROOM_DEPTH / 2f
        val candidates = mutableListOf<Pair<Float, Float>>()
        // 从中心向外螺旋搜索
        for (ring in 0..4) {
            val step = 0.8f + ring * 0.5f
            for (angle in 0..360 step 45) {
                val rad = Math.toRadians(angle.toDouble())
                val x = (center.first + step * kotlin.math.cos(rad).toFloat()).coerceIn(0.5f, 7.5f)
                val y = (center.second + step * kotlin.math.sin(rad).toFloat()).coerceIn(0.5f, 7.5f)
                candidates.add(x to y)
            }
        }
        for ((x, y) in candidates) {
            if (!HomeRoomRules.characterCollides(HomeRoomRules.allPlacements(room, HomeCatalog.byId), x, y)) {
                val candidate = HomeCharacter(x = x, y = y)
                _state.update {
                    it.copy(
                        room = room.copy(revision = room.revision + 1, character = candidate),
                        characterSelected = true,
                        saved = false,
                        error = null,
                    )
                }
                return
            }
        }
        invalid("房间没有角色的落脚空间，先移开一件家具")
    }

    fun addItem(itemId: String) {
        if (_state.value.saving || _state.value.walking || _state.value.avatarBusy) return
        val room = _state.value.room ?: return
        val definition = HomeCatalog.byId[itemId] ?: return
        val candidate = findFreePlacement(room, definition) ?: return invalid("房间没有空位")
        val next = HomeRoomRules.add(room, HomeCatalog.byId, candidate) ?: return invalid("这里放不下")
        _state.update {
            it.copy(room = next, selectedInstanceId = candidate.instanceId, characterSelected = false, saved = false, error = null)
        }
    }

    fun reactToCharacter() {
        val state = _state.value
        if (state.room?.character?.avatar != null && state.avatarCapabilities?.cheer != true) {
            invalid("VRM 动作能力确认中，暂不能打招呼")
            return
        }
        _state.update { it.copy(reactionToken = it.reactionToken + 1) }
    }

    fun setCharacterAppearance(appearance: String) {
        if (_state.value.saving || _state.value.walking || _state.value.avatarBusy) return
        var room = _state.value.room ?: return
        if (room.character == null) {
            moveInCharacter()
            room = _state.value.room ?: return
        }
        val oldAvatarHash = room.character?.avatar?.sha256
        val next = HomeRoomRules.changeCharacterAppearance(room, appearance) ?: return
        if (next == room) return
        oldAvatarHash?.let(::retainAvatarForUnsavedRemoval)
        characterGeneration++
        _state.update { it.copy(room = next, saved = false, error = null) }
    }

    private fun retainAvatarForUnsavedRemoval(hash: String) {
        if (!VrmAvatarReference.isValidHash(hash)) return
        explicitlyRetainedHashes.add(hash)
        avatarStore.pin(roleId, hash, pinToken)
        retainedAvatarHashes.add(hash)
    }

    private fun releaseSavedAvatarHashes(savedHash: String?) {
        val obsolete = (explicitlyRetainedHashes + removedAvatarHashes + failedPendingHashes)
            .filter { it != savedHash }
        for (hash in obsolete) {
            avatarStore.markDisposable(roleId, hash)
            avatarStore.unpin(roleId, hash, pinToken)
            retainedAvatarHashes.remove(hash)
        }
        explicitlyRetainedHashes.clear()
        removedAvatarHashes.clear()
        failedPendingHashes.clear()
        avatarStore.cleanup(roleId, setOfNotNull(savedHash))
    }

    fun standUp() {
        if (_state.value.saving || _state.value.walking) return
        val room = _state.value.room ?: return
        val next = HomeRoomRules.standCharacter(room) ?: return
        if (next != room) publishCharacter(next)
    }

    fun walkCharacterTo(x: Float, y: Float, seatInstanceId: String? = null, seatAnchor: Pair<Float, Float>? = null) {
        val state = _state.value
        if (state.saving || state.walking || state.avatarBusy) return
        val room = state.room ?: return
        if (room.character == null) return
        val path = HomeRoomRules.findWalkingPath(room, x, y) ?: return invalid("走不过去，换个位置吧")
        if (path.isEmpty()) {
            if (seatInstanceId != null) sitAtCurrentCell(seatInstanceId, seatAnchor)
            return
        }
        pendingSeatId = seatInstanceId
        pendingSeatAnchor = seatAnchor
        _state.update { it.copy(walking = true, error = null, saved = false) }
        walkJob?.cancel()
        walkJob = workScope.launch {
            var current = room
            for ((px, py) in path) {
                delay(stepDelayMs)
                val dx = px - current.character!!.x
                val dy = py - current.character!!.y
                // 角色朝向：dx/dy 决定旋转角（0=+y, 90=+x, 180=-y, 270=-x）
                val rotation = when {
                    kotlin.math.abs(dx) < 0.1f && kotlin.math.abs(dy) < 0.1f -> current.character!!.rotation
                    kotlin.math.abs(dy) > kotlin.math.abs(dx) -> if (dy > 0) 0f else 180f
                    else -> if (dx > 0) 90f else 270f
                }
                val latest = _state.value.room ?: return@launch
                val moved = HomeRoomRules.moveCharacter(latest, px, py, rotation)
                if (moved == null) {
                    _state.update { it.copy(walking = false) }
                    invalid("路被家具挡住了")
                    return@launch
                }
                current = moved
                _state.update { it.copy(room = moved) }
            }
            _state.update { it.copy(walking = false, room = current) }
            val seat = pendingSeatId
            val anchor = pendingSeatAnchor
            pendingSeatId = null
            pendingSeatAnchor = null
            if (seat != null) sitAtCurrentCell(seat, anchor)
        }
    }

    fun sitOnSelectedFurniture() {
        val state = _state.value
        if (state.room?.character?.avatar != null && state.avatarCapabilities?.sit != true) {
            return invalid(
                if (state.avatarCapabilities == null) "VRM 动作能力确认中，请稍候"
                else "这个 VRM 还没有适配坐姿，可先恢复内置预设",
            )
        }
        val id = state.selectedInstanceId ?: return invalid("先选一张沙发或扶手椅")
        val room = state.room ?: return
        val target = HomeRoomRules.seatTarget(room, id) ?: return invalid("这张家具还不能坐")
        walkCharacterTo(target.x, target.y, id, target.let { it.x to it.y })
    }

    private fun sitAtCurrentCell(seatInstanceId: String, anchor: Pair<Float, Float>?) {
        val state = _state.value
        if (state.room?.character?.avatar != null && state.avatarCapabilities?.sit != true) {
            pendingSeatId = null
            pendingSeatAnchor = null
            invalid("这个 VRM 尚未确认支持坐姿，已保持站立")
            return
        }
        val room = state.room ?: return
        val next = HomeRoomRules.sitCharacter(room, seatInstanceId, anchor)
        if (next == null) {
            invalid("还没走到座位前")
            return
        }
        publishCharacter(next)
    }

    fun rotateSelected() {
        val state = _state.value
        if (state.saving || state.walking) return
        val room = state.room ?: return
        val id = state.selectedInstanceId ?: return
        val old = room.items.firstOrNull { it.instanceId == id } ?: return
        if (room.character?.seatInstanceId == id) return invalid("先让角色起身，再移动座椅")
        if (HomeCatalog.byId[old.itemId]?.layer == FurnitureLayer.WALL) return
        // 方寸小屋风格：15 度 step 旋转
        val newRotation = HomeRoomRules.normalizeRotation(old.rotation + 15f)
        val next = HomeRoomRules.update(room, HomeCatalog.byId, old.copy(rotation = newRotation))
        if (next == null) invalid("旋转后会碰到其他家具") else publish(next, id)
    }

    /** 方寸小屋风格：自由坐标移动（米，浮点）。 */
    fun moveSelectedTo(x: Float, y: Float) {
        val state = _state.value
        if (state.saving || state.walking) return
        val room = state.room ?: return
        val id = state.selectedInstanceId ?: return
        if (room.character?.seatInstanceId == id) return invalid("先让角色起身，再移动座椅")
        if (!HomeRoomRules.inBounds(x, y)) {
            invalid("已经到房间边缘了")
            return
        }
        val old = room.items.firstOrNull { it.instanceId == id } ?: return
        val next = HomeRoomRules.update(room, HomeCatalog.byId, old.copy(x = x, y = y))
        if (next == null) invalid("这个位置放不下") else publish(next, id)
    }

    fun removeSelected() {
        val state = _state.value
        if (state.saving || state.walking) return
        val room = state.room ?: return
        val id = state.selectedInstanceId ?: return
        val next = HomeRoomRules.remove(room, id)
        _state.update {
            it.copy(room = next, selectedInstanceId = null, characterSelected = false, saved = false, error = null)
        }
    }

    fun reset() {
        if (_state.value.saving || _state.value.walking) return
        val room = _state.value.room ?: return
        _state.update {
            it.copy(
                room = HomeRoomRules.reset(room),
                selectedInstanceId = null,
                characterSelected = false,
                saved = false,
                error = null,
            )
        }
    }

    fun toggleEditMode() {
        _state.update {
            it.copy(
                editMode = !it.editMode,
                selectedInstanceId = null,
                characterSelected = false,
            )
        }
    }

    /** 让角色走到最近的座位家具旁并坐下（无需预先选中家具）。 */
    fun sitAnyAvailable() {
        val state = _state.value
        val room = state.room ?: return
        if (state.saving || state.walking) return
        if (room.character == null) return
        // 找到最近的沙发或扶手椅
        val seats = room.items.filter {
            val def = HomeCatalog.byId[it.itemId]
            def != null && (def.itemId == "couch" || def.itemId == "armchair")
        }
        if (seats.isEmpty()) {
            _state.update { it.copy(avatarWarning = "房间里没有可以坐的家具（沙发/扶手椅）") }
            return
        }
        val nearest = seats.minByOrNull { item ->
            val dx = item.x - room.character.x
            val dy = item.y - room.character.y
            dx * dx + dy * dy
        } ?: return
        _state.update { it.copy(selectedInstanceId = nearest.instanceId, characterSelected = false) }
        sitOnSelectedFurniture()
    }

    fun clearError() {
        _state.update { it.copy(error = null, sceneError = false) }
    }

    fun reportRenderError() {
        _state.update { it.copy(error = "3D 房间加载失败，请重试", sceneError = true) }
    }

    fun retryScene() {
        _state.update { it.copy(error = null, sceneError = false) }
    }

    fun reportProtocolError() {
        _state.update { it.copy(error = "房间操作没有被接受", sceneError = false) }
    }

    /** 坏文件需要用户明确确认后才能重置；调用方负责二次确认。 */
    fun resetUnsafe() {
        val roleId = roleId
        workScope.launch {
            val initial = HomeCatalog.initialRoom(roleId).copy(revision = 1)
            val ok = withContext(ioDispatcher) { store.replaceUnsafeForReset(roleId, initial) }
            if (ok) {
                savedRevision = initial.revision
                _state.update {
                    it.copy(loading = false, room = initial, error = null, saved = true, selectedInstanceId = null)
                }
            } else {
                _state.update { it.copy(error = "重置失败，请检查存储空间") }
            }
        }
    }

    fun save() {
        val current = _state.value
        val room = current.room ?: return
        if (current.saving || current.walking || current.avatarBusy) return
        val expectedRevision = savedRevision ?: room.revision
        val savedRoomRevision = room.revision
        val savedAvatarHash = room.character?.avatar?.sha256
        val savedCharacterGeneration = characterGeneration
        _state.update { it.copy(saving = true, error = null) }
        workScope.launch {
            val ok = persistRoom(roleId, expectedRevision, room)
            if (ok) savedRevision = savedRoomRevision
            if (ok && characterGeneration == savedCharacterGeneration) {
                releaseSavedAvatarHashes(savedAvatarHash)
            }
            _state.update { latest ->
                val unchanged = latest.room?.revision == savedRoomRevision
                val avatarUnchanged = latest.room?.character?.avatar?.sha256 == savedAvatarHash &&
                    characterGeneration == savedCharacterGeneration
                val fullyUnchanged = unchanged && avatarUnchanged
                latest.copy(
                    saving = false,
                    saved = ok && fullyUnchanged,
                    error = when {
                        !ok -> "没有保存成功，请重试"
                        !fullyUnchanged -> "形象或房间又有新变化，请再次保存"
                        else -> null
                    },
                )
            }
        }
    }

    /** ContentResolver 只是薄输入适配；测试可注入任意有界流。 */
    fun importAvatar(input: InputStream?) {
        val state = _state.value
        if (input == null || state.saving || state.walking || state.avatarBusy) {
            runCatching { input?.close() }
            return
        }
        val room = state.room ?: run {
            input.close()
            return
        }
        if (room.character == null) {
            input.close()
            _state.update { it.copy(error = "请先给角色留出一个落脚点，再导入 VRM") }
            return
        }
        val previousCharacter = room.character
        previousCharacter?.avatar?.sha256?.let { explicitlyRetainedHashes.add(it) }
        val request = ++avatarRequest
        pendingSnapshot = previousCharacter
        _state.update {
            it.copy(importingAvatar = true, error = null, avatarWarning = null, pendingAvatar = null)
        }
        workScope.launch {
            val result = withContext(ioDispatcher) {
                try {
                    input.use { avatarStore.import(roleId, it) }
                } catch (_: Exception) {
                    VrmAvatarStore.ImportResult.IoFailure
                }
            }
            if (request != avatarRequest) return@launch
            when (result) {
                is VrmAvatarStore.ImportResult.Rejected -> failAvatarImport(result.issue.userMessage)
                VrmAvatarStore.ImportResult.IoFailure -> failAvatarImport("VRM 无法复制到应用私有目录，请重试")
                is VrmAvatarStore.ImportResult.Success -> {
                    val reference = result.reference
                    pendingHash?.let { if (it != reference.sha256) avatarStore.unpin(roleId, it, pinToken) }
                    pendingHash = reference.sha256
                    avatarStore.pin(roleId, reference.sha256, pinToken)
                    _state.update {
                        it.copy(
                            importingAvatar = false,
                            waitingForAvatarScene = true,
                            pendingAvatar = reference,
                            previewAvatar = reference,
                            avatarCapabilities = null,
                        )
                    }
                }
            }
        }
    }

    /** Web 只有在真实解析、归一化并完成首帧后才能确认这个导入。 */
    fun confirmAvatarLoaded(sha256: String, capabilities: AvatarCapabilities) {
        if (!VrmAvatarReference.isValidHash(sha256)) return
        val state = _state.value
        val pending = state.pendingAvatar
        val current = state.room?.character?.avatar
        if (pending == null) {
            if (current?.sha256 == sha256) {
                _state.update { it.copy(avatarCapabilities = capabilities, error = null) }
            }
            return
        }
        if (pending.sha256 != sha256) return
        val room = state.room ?: return failAvatarImport("房间尚未准备好")
        val previous = room.character ?: pendingSnapshot
        if (previous == null) return failAvatarImport("请先让角色入住房间")
        val nextCharacter = previous.copy(
            avatar = pending,
            pose = CharacterPose.STAND,
            seatInstanceId = null,
            seatAnchorX = null,
            seatAnchorY = null,
        )
        pendingSnapshot = null
        pendingHash = null
        pending?.let { explicitlyRetainedHashes.remove(it.sha256) }
        characterGeneration++
        _state.update {
            it.copy(
                previewAvatar = null,
                room = room.copy(
                    revision = room.revision + 1,
                    character = nextCharacter,
                ),
                waitingForAvatarScene = false,
                pendingAvatar = null,
                avatarCapabilities = capabilities,
                characterSelected = true,
                selectedInstanceId = null,
                saved = false,
                error = null,
                avatarWarning = buildString {
                    append("暂无走路动画，使用平滑位移")
                    if (!capabilities.sit || !capabilities.cheer) append("；坐姿/打招呼未适配")
                },
            )
        }
    }

    fun failAvatarScene(sha256: String? = null, reason: String? = null) {
        val state = _state.value
        val pending = state.pendingAvatar
        if (pending != null || state.waitingForAvatarScene) {
            if (sha256 != null && pending?.sha256 != sha256) return
            failAvatarImport("3D 场景无法打开这个 VRM，请换用导出为内嵌资源的标准模型")
            return
        }
        val character = state.room?.character ?: return
        if (character.avatar == null || (sha256 != null && character.avatar.sha256 != sha256)) return
        val room = state.room ?: return
        character.avatar.sha256.let(::retainAvatarForUnsavedRemoval)
        characterGeneration++
        _state.update {
            it.copy(
                room = room.copy(
                    character = character.copy(
                        avatar = null,
                        pose = CharacterPose.STAND,
                        seatInstanceId = null,
                        seatAnchorX = null,
                        seatAnchorY = null,
                    ),
                ),
                avatarCapabilities = null,
                saved = false,
                error = "当前 VRM 无法被 3D 场景解析，已临时恢复预设；原房间文件未被覆盖",
            )
        }
    }

    private fun failAvatarImport(message: String) {
        pendingSnapshot?.avatar?.sha256?.let { explicitlyRetainedHashes.remove(it) }
        pendingSnapshot = null
        // pendingHash 可能恰好等于此前已移除、仍需保护的旧哈希；不能在这里
        // 把它从 explicit 集合删除。preview 清除后 collector 会释放新导入的 pin。
        val failedHash = pendingHash
        failedHash?.let(failedPendingHashes::add)
        pendingHash = null
        _state.update {
            it.copy(
                importingAvatar = false,
                waitingForAvatarScene = false,
                pendingAvatar = null,
                previewAvatar = null,
                error = message,
            )
        }
    }

    fun cancelPendingAvatar() {
        if (_state.value.pendingAvatar == null) return
        avatarRequest++
        failAvatarImport("已取消导入")
        _state.update { it.copy(error = null) }
    }

    fun removeCustomAvatar() {
        val state = _state.value
        if (state.saving || state.walking || state.avatarBusy) return
        val room = state.room ?: return
        val character = room.character ?: return
        if (character.avatar == null) return
        character.avatar.sha256.let {
            removedAvatarHashes.add(it)
            retainAvatarForUnsavedRemoval(it)
        }
        characterGeneration++
        val next = room.copy(
            revision = room.revision + 1,
            character = character.copy(
                avatar = null,
                pose = CharacterPose.STAND,
                seatInstanceId = null,
                seatAnchorX = null,
                seatAnchorY = null,
            ),
        )
        _state.update {
            it.copy(
                room = next,
                avatarCapabilities = null,
                saved = false,
                error = null,
                avatarWarning = "已恢复内置预设；保存房间后清理不再使用的 VRM 文件",
            )
        }
    }

    fun reportAvatarIoFailure() {
        _state.update { it.copy(error = "无法打开所选文件，请重新选择") }
    }

    fun reportAvatarExportFailure() {
        _state.update { it.copy(error = "无法创建导出文件，请重新选择位置") }
    }

    fun exportAvatar(output: OutputStream?) {
        val reference = _state.value.room?.character?.avatar
        if (output == null || reference == null || _state.value.avatarBusy) {
            runCatching { output?.close() }
            return
        }
        _state.update { it.copy(exportingAvatar = true, error = null) }
        workScope.launch {
            val ok = withContext(ioDispatcher) {
                try {
                    output.use { avatarStore.export(roleId, reference, it) }
                } catch (_: Exception) {
                    false
                }
            }
            _state.update {
                it.copy(
                    exportingAvatar = false,
                    error = if (ok) null else "导出失败，请重试",
                    avatarWarning = if (ok) "已导出当前 VRM 副本" else it.avatarWarning,
                )
            }
        }
    }

    internal val roleIdForWeb: String get() = roleId
    internal val avatarStoreForWeb: VrmAvatarStore get() = avatarStore

    fun allowedAvatarHashes(): Set<String> = buildSet {
        _state.value.room?.character?.avatar?.sha256?.let(::add)
        _state.value.previewAvatar?.sha256?.let(::add)
    }

    fun onClearedRoom() {
        for (hash in retainedAvatarHashes) avatarStore.unpin(roleId, hash, pinToken)
        retainedAvatarHashes.clear()
        pendingHash?.let { avatarStore.unpin(roleId, it, pinToken) }
        activeAvatarHash = null
        pendingHash = null
    }

    override fun onCleared() {
        onClearedRoom()
        super.onCleared()
    }

    private fun publish(room: HomeRoom, selectedId: String) {
        _state.update {
            it.copy(room = room, selectedInstanceId = selectedId, characterSelected = false, saved = false, error = null)
        }
    }

    private fun publishCharacter(room: HomeRoom) {
        _state.update { it.copy(room = room, selectedInstanceId = null, saved = false, error = null) }
    }

    private fun invalid(message: String) {
        _state.update { it.copy(error = message) }
    }

    private fun findFreePlacement(room: HomeRoom, definition: FurnitureDefinition): PlacedFurniture? {
        // 方寸小屋风格：从中心向外螺旋搜索空地，步长 0.5m
        val center = HomeRoomRules.ROOM_WIDTH / 2f to HomeRoomRules.ROOM_DEPTH / 2f
        val candidates = mutableListOf<Pair<Float, Float>>()
        for (ring in 0..8) {
            val step = 0.5f + ring * 0.5f
            for (angle in 0..360 step 30) {
                val rad = Math.toRadians(angle.toDouble())
                val x = (center.first + step * kotlin.math.cos(rad).toFloat()).coerceIn(0.5f, 7.5f)
                val y = (center.second + step * kotlin.math.sin(rad).toFloat()).coerceIn(0.5f, 7.5f)
                candidates.add(x to y)
            }
        }
        for ((x, y) in candidates) {
            val candidate = PlacedFurniture(UUID.randomUUID().toString(), definition.itemId, x, y)
            if (HomeRoomRules.canPlace(room, HomeCatalog.byId, candidate)) return candidate
        }
        return null
    }

    class Factory(private val roleId: String, private val store: HomeRoomStore) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeRoomViewModel(roleId, store) as T
    }
}
