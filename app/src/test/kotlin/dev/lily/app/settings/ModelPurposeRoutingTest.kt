package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 每个用途的候选清单必须只含该用途的模型。
 *
 * 用户不认识「Chat / Vision / TTS」，只认识「陪她聊天」「她帮我点手机」
 * 「她发照片」「她开口」「她听懂」。候选混在一起，用户只能一个个试——
 * 所以清单要先按用途分好。
 */
class ModelPurposeRoutingTest {

    @Test
    fun `操作模型只列能看图的`() {
        val operator = ArkCatalog.modelsFor(ModelPurpose.OPERATOR)
        assertTrue("操作模型不能为空", operator.isNotEmpty())
        assertTrue("操作模型必须都能看图", operator.all { it.vision })
        // 不能看图的纯文本模型不该出现在操作模型里
        val textOnly = ArkCatalog.modelsFor(ModelPurpose.CHAT).filter { !it.vision }
        assertTrue(textOnly.isNotEmpty())
        assertTrue(
            "纯文本模型不该出现在操作模型清单里",
            textOnly.none { t -> operator.any { it.id == t.id } },
        )
    }

    @Test
    fun `聊天模型列全部能聊的`() {
        val chat = ArkCatalog.modelsFor(ModelPurpose.CHAT)
        assertEquals(ArkCatalog.chatModels.size, chat.size)
    }

    @Test
    fun `发图模型只列生图的`() {
        val image = ArkCatalog.modelsFor(ModelPurpose.IMAGE)
        assertEquals(ArkCatalog.imageModels.size, image.size)
        assertTrue(image.all { it.modality == ArkModality.IMAGE })
        // 生图模型不该混进聊天清单
        assertTrue(image.none { i -> ArkCatalog.chatModels.any { it.id == i.id } })
    }

    @Test
    fun `方舟的聊天与发图清单不重叠`() {
        val chatIds = ArkCatalog.modelsFor(ModelPurpose.CHAT).map { it.id }.toSet()
        val imageIds = ArkCatalog.modelsFor(ModelPurpose.IMAGE).map { it.id }.toSet()
        assertTrue(chatIds.intersect(imageIds).isEmpty())
    }

    @Test
    fun `语音的朗读与识别是两套`() {
        assertEquals(listOf("seed-tts-2.0"), VoiceVendor.DOUBAO.modelsFor(ModelPurpose.TTS))
        assertEquals(listOf("volc.seedasr.sauc.duration"), VoiceVendor.DOUBAO.modelsFor(ModelPurpose.ASR))
        // 豆包 3.0 有朗读但没有识别
        assertTrue(VoiceVendor.DOUBAO3.modelsFor(ModelPurpose.TTS).isNotEmpty())
        assertTrue(VoiceVendor.DOUBAO3.modelsFor(ModelPurpose.ASR).isEmpty())
    }

    @Test
    fun `文本厂商不参与语音与发图`() {
        assertFalse(ModelVendor.DEEPSEEK.modelsFor(ModelPurpose.IMAGE).isNotEmpty())
        assertTrue(ModelVendor.DEEPSEEK.modelsFor(ModelPurpose.CHAT).isNotEmpty())
    }

    @Test
    fun `能生图的厂商才列生图模型`() {
        assertTrue(ModelVendor.ARK.modelsFor(ModelPurpose.IMAGE).isNotEmpty())
        assertTrue(ModelVendor.OPENAI.modelsFor(ModelPurpose.IMAGE).isNotEmpty())
        assertTrue(ModelVendor.SILICONFLOW.modelsFor(ModelPurpose.IMAGE).isEmpty())
    }

    @Test
    fun `每个用途都有一句人话说明`() {
        ModelPurpose.entries.forEach { p ->
            assertTrue("${p.name} 缺少说明", p.hint.isNotBlank())
            assertTrue("${p.name} 缺少标题", p.label.isNotBlank())
        }
    }
}
