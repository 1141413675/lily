package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VrmAvatarValidatorTest {
    private val bones = VrmAvatarValidator.requiredBones.sorted()

    private fun humanoid(version: Int): String = if (version == 0) {
        """"humanoid":{"humanBones":[${bones.joinToString(",") {
            """{"bone":"$it","node":${bones.indexOf(it)}}"""
        }}]}"""
    } else {
        """"humanoid":{"humanBones":{${bones.joinToString(",") {
            """"$it":{"node":${bones.indexOf(it)}}"""
        }}}}"""
    }

    private fun document(
        version: Int,
        nodes: String? = null,
        extensions: String? = null,
        extensionsUsed: String? = null,
        extraRoot: String = "",
    ): String {
        val extension = extensions ?: if (version == 0) {
            """"VRM":{"specVersion":"0.0",${humanoid(version)}}"""
        } else {
            """"VRMC_vrm":{"specVersion":"1.0",${humanoid(version)}}"""
        }
        val used = extensionsUsed ?: if (version == 0) """"VRM"""" else """"VRMC_vrm""""
        val nodeJson = nodes ?: bones.joinToString(",") { "{}" }
        return """{"asset":{"version":"2.0"},"extensionsUsed":[$used],
            |"extensions":{$extension},"nodes":[$nodeJson]$extraRoot}""".trimMargin()
    }

    private fun glb(json: String, bin: ByteArray? = null, declaredLength: Int? = null): ByteArray {
        val jsonBytes = json.toByteArray(Charsets.UTF_8).let { bytes ->
            val padding = (4 - bytes.size % 4) % 4
            bytes + ByteArray(padding) { ' '.code.toByte() }
        }
        val binBytes = bin?.let { bytes ->
            val padding = (4 - bytes.size % 4) % 4
            bytes + ByteArray(padding)
        }
        val length = 12 + 8 + jsonBytes.size + (if (binBytes == null) 0 else 8 + binBytes.size)
        val out = ByteArrayOutputStream()
        fun int(value: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
        }
        int(0x46546C67)
        int(2)
        int(declaredLength ?: length)
        int(jsonBytes.size)
        int(0x4E4F534A)
        out.write(jsonBytes)
        if (binBytes != null) {
            int(binBytes.size)
            int(0x004E4942)
            out.write(binBytes)
        }
        return out.toByteArray()
    }

    private fun validate(bytes: ByteArray) = VrmAvatarValidator.validate(
        ByteArrayInputStream(bytes), bytes.size.toLong(),
    )

    private fun assertInvalid(bytes: ByteArray, issue: VrmAvatarValidator.Issue) {
        assertEquals(VrmAvatarValidator.Result.Invalid(issue), validate(bytes))
    }

    @Test
    fun acceptsMinimalVrm0And1WithAllRequiredBones() {
        assertEquals(VrmAvatarValidator.Result.Valid(0), validate(glb(document(0))))
        assertEquals(VrmAvatarValidator.Result.Valid(1), validate(glb(document(1))))
    }

    @Test
    fun rejectsExtensionMismatchAndMissingHumanoid() {
        assertInvalid(glb(document(0, extensions = """"VRM":{"specVersion":"0.0"}""")), VrmAvatarValidator.Issue.MISSING_HUMANOID)
        assertInvalid(glb(document(1, extensions = """"VRMC_vrm":{"specVersion":"1.0"}""")), VrmAvatarValidator.Issue.MISSING_HUMANOID)
        assertInvalid(glb(document(0, extensions = """"VRM":{"specVersion":"0.0"},"VRMC_vrm":{"specVersion":"1.0"}""", extensionsUsed = """"VRM","VRMC_vrm"""")), VrmAvatarValidator.Issue.UNSUPPORTED_VERSION)
        assertInvalid(glb(document(0, extensionsUsed = """"Other_extension"""")), VrmAvatarValidator.Issue.MISSING_EXTENSION)
    }

    @Test
    fun rejectsMissingDuplicateAndOutOfRangeBones() {
        val headNode = bones.indexOf("head")
        val missing = document(0).replace("""{"bone":"head","node":$headNode},""", "")
        assertInvalid(glb(missing), VrmAvatarValidator.Issue.MISSING_HUMANOID)

        val hipsNode = bones.indexOf("hips")
        val duplicate = document(1).replace(
            Regex(""""head":\{"node":\d+\}"""),
            """"head":{"node":$hipsNode}""",
        )
        assertTrue(duplicate.contains(""""head":{"node":$hipsNode}"""))
        assertInvalid(glb(duplicate), VrmAvatarValidator.Issue.INVALID_HUMANOID)

        val outOfRange = document(0).replace(
            Regex("""\{"bone":"hips","node":\d+\}"""),
            """{"bone":"hips","node":999}""",
        )
        assertTrue(outOfRange.contains("""{"bone":"hips","node":999}"""))
        assertInvalid(glb(outOfRange), VrmAvatarValidator.Issue.INVALID_HUMANOID)
    }

    @Test
    fun rejectsNonGlbTruncationBadJsonAndWrongDeclaredLength() {
        assertInvalid("not a model".toByteArray(), VrmAvatarValidator.Issue.NOT_GLB)
        val valid = glb(document(1))
        assertInvalid(valid.copyOf(valid.size - 2), VrmAvatarValidator.Issue.TRUNCATED)
        assertInvalid(glb(document(1), declaredLength = valid.size + 100), VrmAvatarValidator.Issue.TRUNCATED)
        assertInvalid(glb("{broken"), VrmAvatarValidator.Issue.INVALID_JSON)
    }

    @Test
    fun rejectsExternalResourcesAndInvalidIndices() {
        val externalImage = document(0, extraRoot = ""","images":[{"uri":"https://example.com/a.png"}]""")
        assertInvalid(glb(externalImage), VrmAvatarValidator.Issue.EXTERNAL_RESOURCE)

        val externalBuffer = document(1, extraRoot = ""","buffers":[{"byteLength":16,"uri":"model.bin"}]""")
        assertInvalid(glb(externalBuffer), VrmAvatarValidator.Issue.EXTERNAL_RESOURCE)

        val badMesh = document(0, extraRoot = ""","meshes":[{"primitives":[{"attributes":{"POSITION":99}}]}]""")
        assertInvalid(glb(badMesh), VrmAvatarValidator.Issue.INVALID_RESOURCE)

        val badNode = document(1, nodes = """{"mesh":42}""" + "," + bones.drop(1).joinToString(",") { "{}" })
        assertInvalid(glb(badNode), VrmAvatarValidator.Issue.INVALID_RESOURCE)
    }

    @Test
    fun rejectsAnimationSceneMorphAndSparseIndices() {
        val animationNode = ""","animations":[{"samplers":[{"input":0,"output":1}],"channels":[{"sampler":0,"target":{"node":999,"path":"rotation"}}]}]"""
        assertInvalid(glb(document(1, extraRoot = animationNode)), VrmAvatarValidator.Issue.INVALID_RESOURCE)

        val animationSampler = ""","animations":[{"samplers":[{"input":999,"output":1}],"channels":[{"sampler":0,"target":{"node":0,"path":"rotation"}}]}]"""
        assertInvalid(glb(document(1, extraRoot = animationSampler)), VrmAvatarValidator.Issue.INVALID_RESOURCE)

        val sceneRoot = ""","scenes":[{"nodes":[999]}],"scene":0"""
        assertInvalid(glb(document(1, extraRoot = sceneRoot)), VrmAvatarValidator.Issue.INVALID_RESOURCE)

        val morphTarget = ""","meshes":[{"primitives":[{"attributes":{},"targets":[{"POSITION":999}]}]}]"""
        assertInvalid(glb(document(1, extraRoot = morphTarget)), VrmAvatarValidator.Issue.INVALID_RESOURCE)

        val sparse = ""","accessors":[{"count":1,"componentType":5126,"type":"SCALAR","sparse":{"count":1,"indices":{"bufferView":999,"componentType":5121},"values":{"bufferView":1}}}]"""
        assertInvalid(glb(document(1, extraRoot = sparse)), VrmAvatarValidator.Issue.INVALID_RESOURCE)
    }

    @Test
    fun knownVrmNodeFieldsAreCheckedButExtrasAndMinusOneAreNotNodes() {
        val extras = ""","extras":{"node":999,"firstPersonBone":999}"""
        // 在既有 VRM 扩展对象中追加合法的 -1 哨兵和骨骼路径，避免重复 JSON 键。
        val vrm0 = document(0, extraRoot = extras)
            .replaceFirst("\"extensions\":{\"VRM\":{\"specVersion\":\"0.0\",${humanoid(0)}}}", "\"extensions\":{\"VRM\":{\"specVersion\":\"0.0\",${humanoid(0)},\"firstPerson\":{\"firstPersonBone\":-1},\"secondaryAnimation\":{\"boneGroups\":[{\"center\":-1,\"bones\":[0]}],\"colliderGroups\":[{\"node\":1}]}}}")
        assertEquals(VrmAvatarValidator.Result.Valid(0), validate(glb(vrm0)))
        assertEquals(VrmAvatarValidator.Result.Valid(1), validate(glb(document(1, extraRoot = extras))))

        val badFirstPerson = document(0).replaceFirst("\"specVersion\":\"0.0\",", "\"specVersion\":\"0.0\",\"firstPerson\":{\"firstPersonBone\":999},")
        assertInvalid(glb(badFirstPerson), VrmAvatarValidator.Issue.INVALID_RESOURCE)
        val badSpring = document(0).replaceFirst("\"specVersion\":\"0.0\",", "\"specVersion\":\"0.0\",\"secondaryAnimation\":{\"boneGroups\":[{\"center\":-1,\"bones\":[999]}]},")
        assertInvalid(glb(badSpring), VrmAvatarValidator.Issue.INVALID_RESOURCE)

        val base = document(1)
        val badVrm1 = base.replaceFirst("\"extensions\":{", "\"extensions\":{\"VRMC_springBone\":{\"colliders\":[{\"node\":999}]},")
        assertInvalid(glb(badVrm1), VrmAvatarValidator.Issue.INVALID_RESOURCE)
        assertEquals(VrmAvatarValidator.Result.Valid(1), validate(glb(base)))
    }

    @Test
    fun rejectsBufferViewOutsideBinChunk() {
        val doc = document(
            0,
            extraRoot = ""","buffers":[{"byteLength":64}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":64}]""",
        )
        assertInvalid(glb(doc, bin = ByteArray(16)), VrmAvatarValidator.Issue.INVALID_RESOURCE)
    }

    @Test
    fun oversizedDeclaredStreamIsRejectedBeforeReading() {
        val input = object : java.io.InputStream() {
            override fun read(): Int = throw AssertionError("不得读取超限文件")
        }
        assertEquals(
            VrmAvatarValidator.Result.Invalid(VrmAvatarValidator.Issue.TOO_LARGE),
            VrmAvatarValidator.validate(input, VrmAvatarValidator.MAX_BYTES + 1L),
        )
    }

    @Test
    fun deeplyNestedJsonIsRejectedWithoutStackOverflow() {
        val nested = "{\"asset\":{\"version\":\"2.0\"},\"extensionsUsed\":[],\"extensions\":{},\"nodes\":[],\"x\":" +
            "[".repeat(30_000) + "]".repeat(30_000) + "}"
        val result = validate(glb(nested))
        assertTrue("实际=$result", result is VrmAvatarValidator.Result.Invalid)
        assertTrue(
            result == VrmAvatarValidator.Result.Invalid(VrmAvatarValidator.Issue.INVALID_JSON) ||
                result == VrmAvatarValidator.Result.Invalid(VrmAvatarValidator.Issue.JSON_TOO_LARGE),
        )
        assertEquals(VrmAvatarValidator.Result.Valid(1), validate(glb(document(1))))
    }

    @Test
    fun realOfficialSamplesPassWhenProvidedByEnvironment() {
        val dir = System.getenv("LILY_VRM_SAMPLES")?.let(::File)
        assumeTrue("需要 LILY_VRM_SAMPLES 指向仓库外真实样本", dir?.isDirectory == true)
        val v0 = File(dir, "alicia.vrm")
        val v1 = File(dir, "sample1.vrm")
        assumeTrue(v0.isFile && v1.isFile)
        assertEquals(VrmAvatarValidator.Result.Valid(0), VrmAvatarValidator.validate(v0))
        assertEquals(VrmAvatarValidator.Result.Valid(1), VrmAvatarValidator.validate(v1))
        assertTrue(v0.length() <= VrmAvatarValidator.MAX_BYTES)
        assertTrue(v1.length() <= VrmAvatarValidator.MAX_BYTES)
    }
}
