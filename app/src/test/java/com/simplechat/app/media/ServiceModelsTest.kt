package com.simplechat.app.media

import com.simplechat.app.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceModelsTest {
    private fun parse(json: String) = parseServiceModels(Json.parseToJsonElement(json).jsonArray)

    @Test
    fun directoryKeepsOriginalIdsAndIgnoresMalformedOrDuplicateRows() {
        val models = parse(
            """[
               {"id":"  My/GPT-Image:1  ","name":"Artwork"}, "My/GPT-Image:1", "my/gpt-image:1",
               {"model_id":"ali/qwen-vl-max"}, {"model":"voice:one","alias":"CosyVoice2"},
               {"id":""}, {"id":false}, {"id":null}, {"id":42}, {"id":[]}, {"id":"bad\nvalue"},
               " ", null, false, 88, [], {}
            ]""",
        )
        assertEquals(listOf("My/GPT-Image:1", "my/gpt-image:1", "ali/qwen-vl-max", "voice:one"), models.map { it.id })
        assertEquals("Artwork", models.first().name)
        assertEquals("voice:one", rankServiceModels(MediaService.TTS, models).single { it.matches }.model.id)
    }

    @Test
    fun mixedGatewayKeepsImageUnderstandingSeparateFromGenerationAndOtherTasks() {
        val models = parse(
            """[
               "doubao-seedream-5-5-261028", "google/gemini-2.5-flash-image-preview", "OpenAI/gpt-image-1-mini",
               "qwen3.7-flash", "Qwen/Qwen2.5-VL-7B-Instruct", "openai/gpt-4o-mini",
               "BAAI/bge-m3", "text-embedding-3-small", "qwen3-vl-embedding-2b",
               "seed-tts-2.0-standard", "openai/gpt-4o-mini-tts", "speech-02-turbo",
               "qwen-audio-3.0-asr-flash", "gpt-4o-mini-transcribe", "BAAI/bge-reranker-v2-m3",
               "qwen3-vl-reranker-2b", "some-custom-id"
            ]""",
        )
        val expected = mapOf(
            MediaService.IMAGE to models.slice(0..2),
            MediaService.VISION to models.slice(3..5),
            MediaService.EMBEDDING to models.slice(6..8),
            MediaService.TTS to models.slice(9..11),
        )
        for ((service, suitable) in expected) {
            val choices = rankServiceModels(service, models)
            assertEquals(models.toSet(), choices.map { it.model }.toSet())
            assertEquals(suitable.toSet(), choices.filter { it.matches }.map { it.model }.toSet())
            assertTrue(choices.first().reason != null)
            assertTrue(choices.all { it.price == null })
            assertTrue(choices.none { !it.matches && it.reason != null })
        }
    }

    @Test
    fun declaredInputsAndOutputsIdentifyOpaqueIdsAndOverrideNames() {
        val models = parse(
            """[
               {"id":"ep-01","type":"image","architecture":{"input_modalities":["image","text"],"output_modalities":["text"]}},
               {"id":"ep-02","architecture":{"modality":"text+image->image"}},
               {"id":"ep-03","type":"text_embedding"},
               {"id":"ep-04","task":"text-to-speech"},
               {"id":"gpt-4o-mini","architecture":{"modality":"text->text"}},
               {"id":"vision-flash","type":"asr"},
               {"id":"realtime","architecture":{"modality":"text+audio->text+audio"}}
            ]""",
        )
        fun match(service: MediaService) = rankServiceModels(service, models).single { it.matches }.model.id
        assertEquals("ep-01", match(MediaService.VISION))
        assertEquals("ep-02", match(MediaService.IMAGE))
        assertEquals("ep-03", match(MediaService.EMBEDDING))
        assertEquals("ep-04", match(MediaService.TTS))
    }

    @Test
    fun partialCatalogEntriesRetainKnownOutputsAndSpecificServiceMetadata() {
        val models = parse(
            """[
                {"id":"Qwen/Qwen-Image","input_modalities":["text"]},
                {"id":"opaque","sub_type":null,"type":"audio","task":"text-to-speech"},
                {"id":"text-embedding-3-small","architecture":{"input_modalities":["text"]}},
                {"id":"Qwen/Qwen3-VL","architecture":{"modality":"text->text"}}
            ]""",
        )
        fun matches(service: MediaService) = rankServiceModels(service, models).filter { it.matches }.map { it.model.id }
        assertEquals(listOf("Qwen/Qwen-Image"), matches(MediaService.IMAGE))
        assertEquals(listOf("opaque"), matches(MediaService.TTS))
        assertEquals(listOf("text-embedding-3-small"), matches(MediaService.EMBEDDING))
        assertTrue(matches(MediaService.VISION).isEmpty())
    }

    @Test
    fun explicitComparablePricesOutrankVersionLabelsAndUseExactDecimalValues() {
        val models = parse(
            """[
               {"id":"gpt-image-mini","pricing":{"currency":"CNY","unit":"image","price":"0.20"}},
               {"id":"seedream-pro","pricing":{"currency":"CNY","unit":"image","price":0.09}},
               {"id":"flux-schnell","pricing":{"currency":"CNY","unit":"image","price":-1}},
               {"id":"qwen-vl-flash","pricing":{"currency":"USD","unit":"token","price":0.01}}
            ]""",
        )
        val choices = rankServiceModels(MediaService.IMAGE, models)
        assertEquals(listOf("seedream-pro", "gpt-image-mini", "flux-schnell", "qwen-vl-flash"), choices.map { it.model.id })
        assertEquals("0.09 CNY / image", choices.first().price)
        assertEquals(R.string.service_model_reason_rate, choices.first().reason)
        assertNull(choices[2].price)
        assertTrue(choices.drop(1).none { it.reason != null })
    }

    @Test
    fun localImageEstimatesAreNeverAssumedForTheSameModelOnARelay() {
        val list = listOf(ServiceModel(Seedream55Model), ServiceModel("doubao-seedream-5-0-flash"))
        val direct = rankServiceModels(MediaService.IMAGE, list, ArkImageBaseUrl)
        assertEquals(direct, rankServiceModels(MediaService.IMAGE, list, "$ArkImageBaseUrl/images/generations"))
        assertEquals(list.last().id, direct.first().model.id)
        assertEquals(R.string.service_model_reason_estimate, direct.first().reason)
        assertTrue(direct.all { it.price?.startsWith("≈ ") == true })
        val relay = rankServiceModels(MediaService.IMAGE, list, "https://gateway.test/v1")
        assertTrue(relay.none { it.price != null || it.reason == R.string.service_model_reason_estimate })
    }

    @Test
    fun missingOrIncompatibleRatesNeverSuggestPriceSavings() {
        for (other in listOf(
            """{"unit":"image","price":0.05}""",
            """{"currency":"USD","price":0.05}""",
            """{"currency":"USD","unit":"token","price":0.05}""",
            """{"currency":"CNY","unit":"image","price":0.05}""",
            """{"prompt":"0.01","completion":"0.05"}""",
            """{"currency":"USD","unit":"image","price":"1e99999999"}""",
        )) {
            val models = parse(
                """[
                    {"id":"nano-banana-pro","pricing":$other},
                    {"id":"gpt-image-1-mini","pricing":{"currency":"USD","unit":"image","price":0.1}}
                ]""",
            )
            val choices = rankServiceModels(MediaService.IMAGE, models)
            assertEquals("gpt-image-1-mini", choices.first().model.id)
            assertEquals(R.string.service_model_reason_light, choices.first().reason)
            assertTrue(choices.all { it.price == null })
            assertNull(choices.last().reason)
        }
    }

    @Test
    fun noMatchPreservesDirectoryOrderAndOnlyAFewSuggestionsAreHighlighted() {
        val models = listOf("tts-1", "tts-lite", "tts-mini", "tts-flash", "tts-turbo").map { ServiceModel(it) }
        val others = rankServiceModels(MediaService.IMAGE, models)
        assertEquals(models, others.map { it.model })
        assertTrue(others.none { it.matches || it.reason != null })
        val voices = rankServiceModels(MediaService.TTS, models)
        assertEquals(3, voices.count { it.reason != null })
        assertEquals("tts-1", voices.last().model.id)
    }
}
