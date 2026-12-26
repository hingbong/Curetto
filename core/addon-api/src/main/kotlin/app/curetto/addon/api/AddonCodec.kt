package app.curetto.addon.api

import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer

/** JSON codec shared by the host and add-ons for provider protocol payloads. */
object AddonCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    inline fun <reified T> encode(value: T): String =
        json.encodeToString(serializer<T>(), value)

    inline fun <reified T> decode(text: String): T =
        json.decodeFromString(serializer<T>(), text)

    fun encodeDescriptorList(descriptors: List<AddonDescriptor>): String =
        json.encodeToString(ListSerializer(AddonDescriptor.serializer()), descriptors)

    fun decodeDescriptorList(text: String): List<AddonDescriptor> =
        json.decodeFromString(ListSerializer(AddonDescriptor.serializer()), text)

    /**
     * Returns whether a host implementing [hostApiVersion] can talk to [descriptor]. The host
     * must support at least [AddonDescriptor.minHostApiVersion], the minimum must be positive,
     * and [AddonDescriptor.apiVersion] must be at least as high as that minimum.
     */
    fun isCompatible(hostApiVersion: Int, descriptor: AddonDescriptor): Boolean =
        hostApiVersion >= descriptor.minHostApiVersion &&
            descriptor.minHostApiVersion >= 1 &&
            descriptor.apiVersion >= descriptor.minHostApiVersion

    fun encodeSingleValueInput(value: String): String =
        buildJsonObject { put("value", value) }.toString()

    fun decodeSingleValueInput(input: String?): String? {
        val text = input?.takeIf { it.isNotBlank() } ?: return null
        val element = try {
            json.parseToJsonElement(text)
        } catch (error: SerializationException) {
            return null
        } catch (error: IllegalArgumentException) {
            return null
        }
        val value = (element as? JsonObject)?.get("value") ?: return null
        if (value is JsonNull || value !is JsonPrimitive) return null
        return value.contentOrNull
    }
}
