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

        // 生图：DeepSeek 没有生图接口；统一面板没选模型时不做默认兜底
        assertEquals(ModelVendor.ARK.baseUrl, deepSeek.image().baseUrl)
        assertEquals("", deepSeek.image().model)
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
    fun `整包生图模型取统一面板里选的那个`() {
        val runtime = RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(
                    vendor = ModelVendor.ARK,
                    apiKey = "ark-key",
                    imageModel = "doubao-seedream-5-0-pro-260628",
                ),
            ),
        )
        val image = runtime.image()
        assertEquals("doubao-seedream-5-0-pro-260628", image.model)
        assertEquals("ark-key", image.apiKey)
        assertTrue(image.available)
    }

    @Test
    fun `整包生图模型不做任何自动替换`() {
        // 用户选了什么就发什么；是不是这一家的、接口认不认，都留给请求结果说话。
        for (model in listOf("deepseek-chat", "my-custom-image-model")) {
            val runtime = RuntimeCapabilities(
                AppSettings(
                    provisioning = ProvisioningMode.UNIFIED,
                    unified = UnifiedProvider(
                        vendor = ModelVendor.ARK,
                        apiKey = "ark-key",
                        imageModel = model,
                    ),
                ),
            )
            assertEquals("imageModel=$model", model, runtime.image().model)
        }
    }

    @Test
    fun `整包没选生图模型时按未配置处理`() {
        val runtime = RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(vendor = ModelVendor.ARK, apiKey = "ark-key"),
            ),
        )
        val image = runtime.image()
        // 不悄悄补成包里的默认模型，也不假装这项可用。
        assertEquals("", image.model)
        assertFalse(image.available)
    }

    @Test
    fun `整包生图用整包那一把密钥`() {
        val runtime = RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(
                    vendor = ModelVendor.ARK,
                    apiKey = "ark-key",
                    imageModel = ImageSettings.DEFAULT_MODEL,
                ),
            ),
        )
        val image = runtime.image()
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
        // 地址仍指向火山 Seedream；没选模型就不补默认，补上 Key 与模型后才能用
        assertEquals(ModelVendor.ARK.baseUrl, image.baseUrl)
        assertEquals("", image.model)
    }

    @Test
    fun `后台模型未配置时沿用聊天模型`() {
        val chat = ModelSettings(
            baseUrl = "https://example.com/v1",
            model = "chat-model",
            apiKey = "sk-chat",
            vendor = ModelVendor.CUSTOM,
        )
        val runtime = RuntimeCapabilities(AppSettings(chat = chat))
        assertEquals("chat-model", runtime.backgroundModel().model)
        assertEquals("sk-chat", runtime.backgroundModel().apiKey)
    }

    @Test
    fun `后台模型单独配置后只影响后台任务`() {
        val chat = ModelSettings(
            baseUrl = "https://example.com/v1",
            model = "chat-model",
            apiKey = "sk-chat",
            vendor = ModelVendor.CUSTOM,
        )
        val background = ModelSettings(
            baseUrl = "https://background.example/v1",
            model = "small-model",
            apiKey = "sk-bg",
            vendor = ModelVendor.CUSTOM,
        )
        val runtime = RuntimeCapabilities(AppSettings(chat = chat, background = background))
        assertEquals("small-model", runtime.backgroundModel().model)
        assertEquals("https://background.example/v1", runtime.backgroundModel().baseUrl)
        assertEquals("sk-bg", runtime.backgroundModel().apiKey)
        assertEquals("chat-model", runtime.chatModel().model)
    }

    @Test
    fun `整包模式下后台模型复用整包聊天模型`() {
        val runtime = RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(vendor = ModelVendor.ARK, apiKey = "ark-key"),
                background = ModelSettings(
                    baseUrl = "https://background.example/v1",
                    model = "should-not-be-used",
                    apiKey = "sk-bg",
                    vendor = ModelVendor.CUSTOM,
                ),
            ),
        )
        assertEquals(runtime.chatModel().model, runtime.backgroundModel().model)
        assertEquals(runtime.chatModel().baseUrl, runtime.backgroundModel().baseUrl)
    }

    @Test
    fun `整包模式下单独选的后台模型会生效`() {
        val runtime = RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(
                    vendor = ModelVendor.ARK,
                    apiKey = "ark-key",
                    backgroundModel = "doubao-seed-2-0-mini-260428",
                ),
            ),
        )
        assertEquals("doubao-seed-2-0-mini-260428", runtime.backgroundModel().model)
        assertEquals(runtime.chatModel().baseUrl, runtime.backgroundModel().baseUrl)
        assertEquals("ark-key", runtime.backgroundModel().apiKey)
    }

    @Test
    fun `整包模式下不填后台模型就跟随聊天模型`() {
        val runtime = RuntimeCapabilities(
            AppSettings(
                provisioning = ProvisioningMode.UNIFIED,
                unified = UnifiedProvider(vendor = ModelVendor.ARK, apiKey = "ark-key"),
            ),
        )
        assertEquals(runtime.chatModel().model, runtime.backgroundModel().model)
    }
}
