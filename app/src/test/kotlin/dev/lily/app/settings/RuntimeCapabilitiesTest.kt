package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 运行时按整包派发：换服务方只改一处，六项能力一起换。
 * 生图是唯一可以单独指定的一项，单独填了就以它为准。
 */
class RuntimeCapabilitiesTest {

    private fun unified(vendor: ModelVendor, key: String, image: ImageSettings = ImageSettings()) =
        RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(vendor = vendor, apiKey = key),
                image = image,
            ),
        )

    @Test
    fun `切厂商后六项能力都跟着换`() {
        val ark = unified(ModelVendor.ARK, "ark-key")
        val deepSeek = unified(ModelVendor.DEEPSEEK, "sk-deepseek")

        // 对话
        assertEquals(ModelVendor.ARK.baseUrl, ark.chat().baseUrl)
        assertEquals(ModelVendor.DEEPSEEK.baseUrl, deepSeek.chat().baseUrl)
        assertNotEquals(ark.chat().model, deepSeek.chat().model)

        // 看图
        assertEquals(VendorCapabilityPack.DEEPSEEK_VISION_MODEL, deepSeek.vision().model)
        assertTrue(ark.vision().model.startsWith("doubao", ignoreCase = true))

        // 联网搜索
        assertEquals(CapabilityTransport.ARK_WEB_SEARCH, ark.search().transport)
        assertEquals(CapabilityTransport.DEEPSEEK_SEARCH, deepSeek.search().transport)
        assertEquals("ark-key", ark.search().apiKey)
        assertEquals("sk-deepseek", deepSeek.search().apiKey)

        // 读链接
        assertEquals(CapabilityTransport.HTTP_FETCH, ark.readUrl().transport)
        assertEquals(CapabilityTransport.DEEPSEEK_FETCH, deepSeek.readUrl().transport)

        // 语音：火山包豆包，DeepSeek 包它自家的
        assertEquals(CapabilityTransport.DOUBAO_VOICE, ark.voice().transport)
        assertEquals(CapabilityTransport.DEEPSEEK_VOICE, deepSeek.voice().transport)

        // 生图：DeepSeek 没有生图接口，默认仍指向火山 Seedream
        assertEquals(ModelVendor.ARK.baseUrl, deepSeek.image().baseUrl)
        assertEquals(ImageSettings.DEFAULT_MODEL, deepSeek.image().model)
    }

    @Test
    fun `生图单独指定优先于整包`() {
        val own = ImageSettings(
            vendor = ModelVendor.OPENAI,
            baseUrl = "https://images.example/v1",
            model = "my-image-model",
            apiKey = "sk-image-own",
        )
        for (vendor in listOf(ModelVendor.ARK, ModelVendor.DEEPSEEK)) {
            val image = unified(vendor, "model-key", own).image()
            assertEquals("单独指定的地址优先", "https://images.example/v1", image.baseUrl)
            assertEquals("单独指定的模型优先", "my-image-model", image.model)
            assertEquals("单独指定的密钥优先", "sk-image-own", image.apiKey)
            assertTrue(image.available)
        }
    }

    @Test
    fun `整包生图用整包那一把密钥`() {
        val image = unified(ModelVendor.ARK, "ark-key").image()
        assertEquals(ModelVendor.ARK.baseUrl, image.baseUrl)
        assertEquals("ark-key", image.apiKey)
        assertTrue(image.available)
    }

    @Test
    fun `整包里只换生图模型不会丢密钥`() {
        val image = unified(
            ModelVendor.ARK,
            "ark-key",
            ImageSettings(model = "doubao-seedream-5-0-lite-260915"),
        ).image()
        assertEquals("doubao-seedream-5-0-lite-260915", image.model)
        assertEquals("ark-key", image.apiKey)
        assertTrue(image.available)
    }

    @Test
    fun `DeepSeek 包没填生图 Key 时发图不可用，但位置仍在`() {
        val image = unified(ModelVendor.DEEPSEEK, "sk-deepseek").image()
        // 不能拿 DeepSeek 的 Key 去调 Seedream
        assertEquals("", image.apiKey)
        assertFalse(image.available)
        // 地址与模型仍默认指向火山 Seedream，用户补一把 Key 就能用
        assertEquals(ModelVendor.ARK.baseUrl, image.baseUrl)
        assertEquals(ImageSettings.DEFAULT_MODEL, image.model)
    }
}
