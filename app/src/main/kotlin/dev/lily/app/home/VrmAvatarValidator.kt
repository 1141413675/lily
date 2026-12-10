package dev.lily.app.home

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** VRM 是不可信输入；这里只做有界结构预检，不执行模型中的任何内容。 */
object VrmAvatarValidator {
    const val MAX_BYTES = 20 * 1024 * 1024
    const val MAX_JSON_BYTES = 8 * 1024 * 1024
    const val MAX_TRIANGLES = 200_000
    private const val MAX_JSON_DEPTH = 128
    private const val GLB_MAGIC = 0x46546C67
    private const val GLB_VERSION = 2
    private const val JSON_CHUNK = 0x4E4F534A
    private const val BIN_CHUNK = 0x004E4942

    val requiredBones = setOf(
        "hips", "spine", "head",
        "leftUpperLeg", "leftLowerLeg", "leftFoot",
        "rightUpperLeg", "rightLowerLeg", "rightFoot",
        "leftUpperArm", "leftLowerArm", "leftHand",
        "rightUpperArm", "rightLowerArm", "rightHand",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    sealed interface Result {
        data class Valid(val specVersion: Int) : Result
        data class Invalid(val issue: Issue) : Result
    }

    enum class Issue(val userMessage: String) {
        TOO_LARGE("VRM 不能超过 20 MiB"),
        TOO_COMPLEX("这个模型太精细，手机上会卡。最多支持约 20 万面，请用 VRoid Studio 导出时开启 Meshopt 压缩"),
        EMPTY("请选择有效的 VRM 文件"),
        NOT_GLB("这不是有效的 VRM（需要 GLB 格式）"),
        TRUNCATED("VRM 文件不完整，请重新导出后再试"),
        INVALID_JSON("VRM 的模型描述无法读取"),
        JSON_TOO_LARGE("VRM 的模型描述过大"),
        UNSUPPORTED_VERSION("仅支持 VRM 0.x 或 1.0"),
        MISSING_EXTENSION("文件缺少 VRM 扩展信息"),
        MISSING_HUMANOID("VRM 缺少必要的 Humanoid 骨骼"),
        INVALID_HUMANOID("VRM 的 Humanoid 骨骼映射无效"),
        INVALID_RESOURCE("VRM 内嵌资源或节点索引无效"),
        EXTERNAL_RESOURCE("VRM 不能引用外部资源，请导出为内嵌资源的 GLB"),
        IO("暂时无法读取这个文件，请重试"),
    }

    fun validate(file: File): Result {
        if (!file.isFile) return Result.Invalid(Issue.EMPTY)
        if (file.length() > MAX_BYTES) return Result.Invalid(Issue.TOO_LARGE)
        if (file.length() < 20) return Result.Invalid(Issue.NOT_GLB)
        return try {
            file.inputStream().use { validate(it, declaredSize = file.length()) }
        } catch (_: Exception) {
            Result.Invalid(Issue.IO)
        }
    }

    /**
     * 校验完整 GLB 的 chunk 边界与 JSON 中的索引。调用方提供的 [declaredSize]
     * 必须是实际流长度；超过上限时在读取文件头前拒绝。
     */
    fun validate(input: InputStream, declaredSize: Long): Result {
        if (declaredSize > MAX_BYTES) return Result.Invalid(Issue.TOO_LARGE)
        if (declaredSize <= 0) return Result.Invalid(Issue.EMPTY)
        if (declaredSize < 20) return Result.Invalid(Issue.NOT_GLB)
        return try {
            val stream = BoundedReader(input, declaredSize)
            val header = stream.readExact(12) ?: return invalid(Issue.TRUNCATED)
            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (h.int != GLB_MAGIC) return invalid(Issue.NOT_GLB)
            if (h.int != GLB_VERSION) return invalid(Issue.UNSUPPORTED_VERSION)
            val glbLength = h.int.toLong() and 0xffffffffL
            if (glbLength != declaredSize || glbLength < 20) return invalid(Issue.TRUNCATED)

            val chunkHeader = stream.readExact(8) ?: return invalid(Issue.TRUNCATED)
            val c = ByteBuffer.wrap(chunkHeader).order(ByteOrder.LITTLE_ENDIAN)
            val jsonLength = c.int.toLong() and 0xffffffffL
            if (c.int != JSON_CHUNK || jsonLength <= 0) return invalid(Issue.NOT_GLB)
            if (jsonLength > MAX_JSON_BYTES) return invalid(Issue.JSON_TOO_LARGE)
            if (12L + 8L + jsonLength > glbLength) return invalid(Issue.TRUNCATED)
            val jsonBytes = stream.readExact(jsonLength.toInt()) ?: return invalid(Issue.TRUNCATED)
            val jsonText = jsonBytes.decodeToString()
            if (!hasSafeJsonNesting(jsonText)) return invalid(Issue.INVALID_JSON)
            val root = try {
                json.parseToJsonElement(jsonText) as? JsonObject
                    ?: return invalid(Issue.INVALID_JSON)
            } catch (_: Exception) {
                return invalid(Issue.INVALID_JSON)
            } catch (_: StackOverflowError) {
                return invalid(Issue.INVALID_JSON)
            }

            var binLength = 0L
            var seenBin = false
            var previousChunkEnd = 12L + 8L + jsonLength
            while (stream.remaining > 0) {
                if (stream.remaining < 8) return invalid(Issue.TRUNCATED)
                val raw = stream.readExact(8) ?: return invalid(Issue.TRUNCATED)
                val chunk = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                val length = chunk.int.toLong() and 0xffffffffL
                val type = chunk.int
                if (length > stream.remaining || length > glbLength) return invalid(Issue.TRUNCATED)
                if (type == BIN_CHUNK) {
                    if (seenBin) return invalid(Issue.INVALID_RESOURCE)
                    seenBin = true
                    binLength = length
                }
                if (length > 0 && stream.skipFully(length) == false) return invalid(Issue.TRUNCATED)
                previousChunkEnd += 8L + length
            }
            if (previousChunkEnd != glbLength) return invalid(Issue.TRUNCATED)
            validateDocument(root, binLength)
        } catch (_: OutOfMemoryError) {
            invalid(Issue.JSON_TOO_LARGE)
        } catch (_: StackOverflowError) {
            invalid(Issue.INVALID_JSON)
        } catch (_: Exception) {
            invalid(Issue.INVALID_RESOURCE)
        }
    }

    /** 线性扫描 JSON 字符串内外的括号深度，避免把恶意深层结构交给递归解析器。 */
    private fun hasSafeJsonNesting(text: String): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (char in text) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                '[', '{' -> if (++depth > MAX_JSON_DEPTH) return false
                ']', '}' -> {
                    if (--depth < 0) return false
                }
            }
        }
        return depth == 0 && !inString
    }

    private fun validateDocument(root: JsonObject, binLength: Long): Result {
        val asset = root["asset"] as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
        val assetVersion = asset.string("version") ?: return invalid(Issue.INVALID_RESOURCE)
        if (!assetVersion.startsWith("2.")) return invalid(Issue.UNSUPPORTED_VERSION)

        rejectExternalUris(root)?.let { return it }
        val extensions = root["extensions"] as? JsonObject
            ?: return invalid(Issue.MISSING_EXTENSION)
        val used = (root["extensionsUsed"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        val has0 = "VRM" in extensions
        val has1 = "VRMC_vrm" in extensions
        if (has0 == has1) return invalid(Issue.UNSUPPORTED_VERSION)

        val version: Int
        val humanoid: JsonObject
        if (has0) {
            if ("VRM" !in used) return invalid(Issue.MISSING_EXTENSION)
            version = 0
            val vrm = extensions["VRM"] as? JsonObject ?: return invalid(Issue.MISSING_EXTENSION)
            val spec = vrm.string("specVersion") ?: return invalid(Issue.UNSUPPORTED_VERSION)
            if (!spec.startsWith("0.")) return invalid(Issue.UNSUPPORTED_VERSION)
            humanoid = vrm["humanoid"] as? JsonObject ?: return invalid(Issue.MISSING_HUMANOID)
        } else {
            if ("VRMC_vrm" !in used) return invalid(Issue.MISSING_EXTENSION)
            version = 1
            val vrm = extensions["VRMC_vrm"] as? JsonObject ?: return invalid(Issue.MISSING_EXTENSION)
            val spec = vrm.string("specVersion") ?: return invalid(Issue.UNSUPPORTED_VERSION)
            if (spec != "1.0" && spec != "1.0-beta") return invalid(Issue.UNSUPPORTED_VERSION)
            humanoid = vrm["humanoid"] as? JsonObject ?: return invalid(Issue.MISSING_HUMANOID)
        }

        val nodes = root["nodes"] as? JsonArray ?: return invalid(Issue.INVALID_HUMANOID)
        val nodeCount = nodes.size
        val boneNodes = HashMap<String, Int>()
        val mappedNodes = HashSet<Int>()
        if (version == 0) {
            val bones = humanoid["humanBones"] as? JsonArray ?: return invalid(Issue.MISSING_HUMANOID)
            for (element in bones) {
                val bone = element as? JsonObject ?: return invalid(Issue.INVALID_HUMANOID)
                val name = bone.string("bone") ?: return invalid(Issue.INVALID_HUMANOID)
                val node = bone.int("node") ?: return invalid(Issue.INVALID_HUMANOID)
                if (name in boneNodes) return invalid(Issue.INVALID_HUMANOID)
                if (node !in 0 until nodeCount || !mappedNodes.add(node)) {
                    return invalid(Issue.INVALID_HUMANOID)
                }
                boneNodes[name] = node
            }
        } else {
            val bones = humanoid["humanBones"] as? JsonObject
                ?: return invalid(Issue.MISSING_HUMANOID)
            for ((name, value) in bones) {
                val bone = value as? JsonObject ?: return invalid(Issue.INVALID_HUMANOID)
                val node = bone.int("node") ?: return invalid(Issue.INVALID_HUMANOID)
                if (node !in 0 until nodeCount || !mappedNodes.add(node)) {
                    return invalid(Issue.INVALID_HUMANOID)
                }
                boneNodes[name] = node
            }
        }
        if (requiredBones.any { it !in boneNodes }) return invalid(Issue.MISSING_HUMANOID)

        validateVrmNodeReferences(root, version, nodeCount)?.let { return it }
        validateIndexGraph(root, nodeCount, binLength)?.let { return it }
        validatePerformanceBudget(root)?.let { return it }
        return Result.Valid(version)
    }

    /** 只解释已知扩展中的节点字段；extras 是任意用户数据，绝不能按节点索引解读。 */
    private fun validateVrmNodeReferences(root: JsonObject, version: Int, nodeCount: Int): Result? {
        val extensions = root["extensions"] as? JsonObject ?: return null
        fun checkNode(value: JsonElement?, allowMinusOne: Boolean = false): Boolean {
            if (value == null) return true
            val index = (value as? JsonPrimitive)?.intOrNull ?: return false
            if (allowMinusOne && index == -1) return true
            return index in 0 until nodeCount
        }
        fun checkNodeArray(value: JsonElement?): Boolean {
            if (value == null) return true
            val array = value as? JsonArray ?: return false
            return array.all { checkNode(it) }
        }
        fun checkObjects(array: JsonElement?, block: (JsonObject) -> Boolean): Boolean {
            if (array == null) return true
            val items = array as? JsonArray ?: return false
            return items.all { it is JsonObject && block(it) }
        }
        if (version == 0) {
            val vrm = extensions["VRM"] as? JsonObject ?: return invalid(Issue.MISSING_EXTENSION)
            val firstPerson = vrm["firstPerson"] as? JsonObject
            if (firstPerson != null && !checkNode(firstPerson["firstPersonBone"], allowMinusOne = true)) {
                return invalid(Issue.INVALID_RESOURCE)
            }
            val secondary = vrm["secondaryAnimation"] as? JsonObject
            if (secondary != null) {
                if (!checkObjects(secondary["boneGroups"]) { group ->
                        checkNode(group["center"], allowMinusOne = true) && checkNodeArray(group["bones"])
                    } || !checkObjects(secondary["colliderGroups"]) { group -> checkNode(group["node"]) }
                ) return invalid(Issue.INVALID_RESOURCE)
            }
        } else {
            val spring = extensions["VRMC_springBone"] as? JsonObject
            if (spring != null) {
                if (!checkObjects(spring["colliders"]) { it["node"] == null || checkNode(it["node"]) } ||
                    !checkObjects(spring["springs"]) { springValue ->
                        checkNode(springValue["center"], allowMinusOne = true) &&
                            checkObjects(springValue["joints"]) { joint -> checkNode(joint["node"]) }
                    }
                ) return invalid(Issue.INVALID_RESOURCE)
            }
            val constraints = extensions["VRMC_node_constraint"] as? JsonObject
            if (constraints != null) {
                val constraintsArray = constraints["constraints"] as? JsonArray
                if (constraintsArray == null || !constraintsArray.all { element ->
                        val constraint = element as? JsonObject ?: return@all false
                        val extensionsValue = constraint["extensions"] as? JsonObject
                        listOf("VRMC_node_constraint_aim", "VRMC_node_constraint_roll", "VRMC_node_constraint_rotation")
                            .mapNotNull { extensionsValue?.get(it) as? JsonObject }
                            .all { checkNode(it["source"]) }
                    }
                ) return invalid(Issue.INVALID_RESOURCE)
            }
            val vrm = extensions["VRMC_vrm"] as? JsonObject ?: return invalid(Issue.MISSING_EXTENSION)
            val firstPerson = vrm["firstPerson"] as? JsonObject
            if (firstPerson != null &&
                !checkObjects(firstPerson["meshAnnotations"]) { checkNode(it["node"]) }
            ) return invalid(Issue.INVALID_RESOURCE)
            val expressions = (vrm["expressions"] as? JsonObject)
            val preset = expressions?.get("preset") as? JsonObject
            val custom = expressions?.get("custom") as? JsonObject
            val expressionGroups = listOfNotNull(preset, custom).flatMap { it.values }
            for (groupElement in expressionGroups) {
                val group = groupElement as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                if (!checkObjects(group["morphTargetBinds"]) { checkNode(it["node"]) }) {
                    return invalid(Issue.INVALID_RESOURCE)
                }
            }
        }
        return null
    }

    private fun validateIndexGraph(root: JsonObject, nodeCount: Int, binLength: Long): Result? {
        val bufferViews = root["bufferViews"] as? JsonArray ?: JsonArray(emptyList())
        val accessors = root["accessors"] as? JsonArray ?: JsonArray(emptyList())
        val meshes = root["meshes"] as? JsonArray ?: JsonArray(emptyList())
        val skins = root["skins"] as? JsonArray ?: JsonArray(emptyList())
        val buffers = root["buffers"] as? JsonArray ?: JsonArray(emptyList())
        val animations = root["animations"] as? JsonArray ?: JsonArray(emptyList())

        fun optionalIndexValid(obj: JsonObject, key: String, indices: IntRange): Boolean {
            if (key !in obj) return true
            val index = obj.int(key) ?: return false
            return index in indices
        }

        for ((index, element) in buffers.withIndex()) {
            val buffer = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            val byteLength = buffer.int("byteLength") ?: return invalid(Issue.INVALID_RESOURCE)
            if (byteLength <= 0) return invalid(Issue.INVALID_RESOURCE)
            if (buffer["uri"] == null && index == 0 && byteLength > binLength) {
                return invalid(Issue.INVALID_RESOURCE)
            }
        }
        for (element in bufferViews) {
            val view = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            val buffer = view.int("buffer") ?: return invalid(Issue.INVALID_RESOURCE)
            val offset = view.int("byteOffset") ?: 0
            val length = view.int("byteLength") ?: return invalid(Issue.INVALID_RESOURCE)
            if (buffer !in buffers.indices || offset < 0 || length <= 0) {
                return invalid(Issue.INVALID_RESOURCE)
            }
            val bufferLength = (buffers[buffer] as? JsonObject)?.int("byteLength")
                ?: return invalid(Issue.INVALID_RESOURCE)
            if (offset.toLong() + length > bufferLength) return invalid(Issue.INVALID_RESOURCE)
            if (buffer == 0 && view["byteOffset"] != null && offset.toLong() + length > binLength) {
                return invalid(Issue.INVALID_RESOURCE)
            }
        }
        for (element in accessors) {
            val accessor = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            if (!optionalIndexValid(accessor, "bufferView", bufferViews.indices)) {
                return invalid(Issue.INVALID_RESOURCE)
            }
            val sparse = accessor["sparse"] as? JsonObject
            if ("sparse" in accessor && sparse == null) return invalid(Issue.INVALID_RESOURCE)
            if (sparse != null) {
                val indices = sparse["indices"] as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                val values = sparse["values"] as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                if (!optionalIndexValid(indices, "bufferView", bufferViews.indices) ||
                    !optionalIndexValid(values, "bufferView", bufferViews.indices)
                ) {
                    return invalid(Issue.INVALID_RESOURCE)
                }
            }
            val count = accessor.int("count") ?: return invalid(Issue.INVALID_RESOURCE)
            if (count <= 0) return invalid(Issue.INVALID_RESOURCE)
            val componentType = accessor.int("componentType") ?: return invalid(Issue.INVALID_RESOURCE)
            if (componentType !in setOf(5120, 5121, 5122, 5123, 5125, 5126)) {
                return invalid(Issue.INVALID_RESOURCE)
            }
            if (accessor.string("type") !in setOf("SCALAR", "VEC2", "VEC3", "VEC4", "MAT2", "MAT3", "MAT4")) {
                return invalid(Issue.INVALID_RESOURCE)
            }
        }
        for (element in meshes) {
            val mesh = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            val primitives = mesh["primitives"] as? JsonArray ?: return invalid(Issue.INVALID_RESOURCE)
            for (primitiveElement in primitives) {
                val primitive = primitiveElement as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                if (!optionalIndexValid(primitive, "indices", accessors.indices)) {
                    return invalid(Issue.INVALID_RESOURCE)
                }
                val attributes = primitive["attributes"] as? JsonObject
                    ?: return invalid(Issue.INVALID_RESOURCE)
                for (value in attributes.values) {
                    val index = (value as? JsonPrimitive)?.intOrNull
                        ?: return invalid(Issue.INVALID_RESOURCE)
                    if (index !in accessors.indices) return invalid(Issue.INVALID_RESOURCE)
                }
                val targets = primitive["targets"] as? JsonArray ?: continue
                for (targetElement in targets) {
                    val target = targetElement as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                    for (value in target.values) {
                        val index = (value as? JsonPrimitive)?.intOrNull
                            ?: return invalid(Issue.INVALID_RESOURCE)
                        if (index !in accessors.indices) return invalid(Issue.INVALID_RESOURCE)
                    }
                }
            }
        }
        for (element in skins) {
            val skin = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            val joints = skin["joints"] as? JsonArray ?: return invalid(Issue.INVALID_RESOURCE)
            if (joints.isEmpty()) return invalid(Issue.INVALID_RESOURCE)
            for (joint in joints) {
                val index = (joint as? JsonPrimitive)?.intOrNull
                    ?: return invalid(Issue.INVALID_RESOURCE)
                if (index !in 0 until nodeCount) return invalid(Issue.INVALID_RESOURCE)
            }
            if (!optionalIndexValid(skin, "skeleton", 0 until nodeCount) ||
                !optionalIndexValid(skin, "inverseBindMatrices", accessors.indices)
            ) {
                return invalid(Issue.INVALID_RESOURCE)
            }
        }
        for (element in root["nodes"] as? JsonArray ?: return invalid(Issue.INVALID_RESOURCE)) {
            val node = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            if (!optionalIndexValid(node, "mesh", meshes.indices) ||
                !optionalIndexValid(node, "skin", skins.indices)
            ) {
                return invalid(Issue.INVALID_RESOURCE)
            }
            val children = node["children"] as? JsonArray ?: continue
            for (child in children) {
                val index = (child as? JsonPrimitive)?.intOrNull
                    ?: return invalid(Issue.INVALID_RESOURCE)
                if (index !in 0 until nodeCount) return invalid(Issue.INVALID_RESOURCE)
            }
        }
        val scenes = root["scenes"] as? JsonArray ?: JsonArray(emptyList())
        if (!optionalIndexValid(root, "scene", scenes.indices)) return invalid(Issue.INVALID_RESOURCE)
        for (element in scenes) {
            val scene = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            val roots = scene["nodes"] as? JsonArray ?: continue
            for (rootNode in roots) {
                val index = (rootNode as? JsonPrimitive)?.intOrNull
                    ?: return invalid(Issue.INVALID_RESOURCE)
                if (index !in 0 until nodeCount) return invalid(Issue.INVALID_RESOURCE)
            }
        }
        for (element in animations) {
            val animation = element as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
            val samplers = animation["samplers"] as? JsonArray ?: return invalid(Issue.INVALID_RESOURCE)
            val channels = animation["channels"] as? JsonArray ?: return invalid(Issue.INVALID_RESOURCE)
            for (samplerElement in samplers) {
                val sampler = samplerElement as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                if ("input" !in sampler || "output" !in sampler ||
                    !optionalIndexValid(sampler, "input", accessors.indices) ||
                    !optionalIndexValid(sampler, "output", accessors.indices)
                ) {
                    return invalid(Issue.INVALID_RESOURCE)
                }
            }
            for (channelElement in channels) {
                val channel = channelElement as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                if ("sampler" !in channel || !optionalIndexValid(channel, "sampler", samplers.indices)) {
                    return invalid(Issue.INVALID_RESOURCE)
                }
                val target = channel["target"] as? JsonObject ?: return invalid(Issue.INVALID_RESOURCE)
                if (!optionalIndexValid(target, "node", 0 until nodeCount)) {
                    return invalid(Issue.INVALID_RESOURCE)
                }
            }
        }
        return null
    }

    private fun rejectExternalUris(element: JsonElement): Result? {
        when (element) {
            is JsonObject -> for ((key, value) in element) {
                if (key == "uri") {
                    val uri = (value as? JsonPrimitive)?.contentOrNull
                        ?: return invalid(Issue.EXTERNAL_RESOURCE)
                    if (!uri.startsWith("data:")) return invalid(Issue.EXTERNAL_RESOURCE)
                }
                rejectExternalUris(value)?.let { return it }
            }
            is JsonArray -> for (value in element) rejectExternalUris(value)?.let { return it }
            else -> Unit
        }
        return null
    }

    private fun validatePerformanceBudget(root: JsonObject): Result? {
        // 三角面数上限 = 所有 primitive 的 indices 访问器 count 之和 / 3
        val accessors = root["accessors"] as? JsonArray ?: JsonArray(emptyList())
        val meshes = root["meshes"] as? JsonArray ?: JsonArray(emptyList())
        var triangleCount = 0L
        for (element in meshes) {
            val mesh = element as? JsonObject ?: continue
            val primitives = mesh["primitives"] as? JsonArray ?: continue
            for (primitiveElement in primitives) {
                val primitive = primitiveElement as? JsonObject ?: continue
                val indicesIndex = primitive.int("indices")
                if (indicesIndex != null) {
                    val accessor = accessors.getOrNull(indicesIndex) as? JsonObject ?: continue
                    val count = accessor.int("count") ?: continue
                    triangleCount += count / 3
                }
            }
        }
        if (triangleCount > MAX_TRIANGLES) return invalid(Issue.TOO_COMPLEX)

        // 动画通道数和采样上限——过多会导致每帧 CPU 插值开销
        val animations = root["animations"] as? JsonArray ?: return null
        for (animationElement in animations) {
            val animation = animationElement as? JsonObject ?: continue
            val samplers = animation["samplers"] as? JsonArray ?: continue
            val channels = animation["channels"] as? JsonArray ?: continue
            if (channels.size > 120) return invalid(Issue.TOO_COMPLEX)
            var totalSamples = 0L
            for (samplerElement in samplers) {
                val sampler = samplerElement as? JsonObject ?: continue
                val outputIndex = sampler.int("output") ?: continue
                val accessor = accessors.getOrNull(outputIndex) as? JsonObject ?: continue
                val count = accessor.int("count") ?: continue
                totalSamples += count
            }
            // 每通道平均采样超 5000 帧 = 1 分钟以上的长循环动画
            if (channels.isNotEmpty() && totalSamples / channels.size > 5000) {
                return invalid(Issue.TOO_COMPLEX)
            }
        }
        return null
    }

    private fun invalid(issue: Issue) = Result.Invalid(issue)

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private class BoundedReader(private val input: InputStream, private val limit: Long) {
        private var consumed = 0L
        val remaining: Long get() = limit - consumed

        init {
            require(limit >= 0)
        }

        fun readExact(count: Int): ByteArray? {
            if (count < 0 || count.toLong() > remaining) return null
            val bytes = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(bytes, offset, count - offset)
                if (read < 0) return null
                offset += read
                consumed += read
            }
            return bytes
        }

        fun skipFully(count: Long): Boolean? {
            if (count < 0 || count > remaining) return false
            var left = count
            val buffer = ByteArray(16 * 1024)
            while (left > 0) {
                val requested = minOf(left, buffer.size.toLong()).toInt()
                val read = input.read(buffer, 0, requested)
                if (read < 0) return false
                left -= read
                consumed += read
            }
            return true
        }
    }
}
