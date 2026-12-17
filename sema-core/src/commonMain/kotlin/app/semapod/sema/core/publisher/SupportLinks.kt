/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** A page where listeners can give a podcast money. [title] is the publisher's wording; null if there is none. */
data class SupportLink(val url: String, val title: String? = null) {
    /** "Patreon", or the address's host for a page of the podcast's own. */
    val service: String get() = SupportLinks.service(url)?.name ?: SupportLinks.host(url)
}

/**
 * S5-56: how a podcast asks for support. First what its feed says in so many words (`podcast:funding`, Podlove's
 * `rel="payment"`), then addresses of known support services in its description, then in its episodes' notes. A
 * single episode may link a guest's Patreon, so a link from the notes has to be in half of the newest episodes.
 */
object SupportLinks {
    /** One service; [ownHost]: each podcast has its own subdomain, so the address needs no path. */
    internal class Service(val name: String, val ownHost: Boolean, vararg val hosts: String)

    private val SERVICES = listOf(
        Service("Patreon", false, "patreon.com"),
        Service("Steady", false, "steady.page", "steadyhq.com"),
        Service("PayPal", false, "paypal.com", "paypal.me"),
        Service("Ko-fi", false, "ko-fi.com"),
        Service("Buy Me a Coffee", false, "buymeacoffee.com", "coff.ee"),
        Service("Liberapay", false, "liberapay.com"),
        Service("Open Collective", false, "opencollective.com"),
        Service("Tipeee", false, "tipeee.com"),
        Service("Donorbox", false, "donorbox.org"),
        Service("betterplace", false, "betterplace.org", "betterplace.me"),
        Service("Apoia.se", false, "apoia.se"),
        Service("Supporting Cast", true, "supportingcast.fm"),
        Service("Supercast", true, "supercast.com"),
        Service("Memberful", true, "memberful.com"),
    )

    private val URL = Regex("""https?://[^\s"'<>()\[\]{}|\\^`]+""", RegexOption.IGNORE_CASE)

    /** "&" as show notes write it inside an address. */
    private val AMPERSAND = Regex("&(?:amp|#0*38|#x0*26);", RegexOption.IGNORE_CASE)

    /** Pages of a service that aren't about supporting: single posts, sign-in, legal texts. */
    private val ELSEWHERE = setOf("posts", "post", "login", "signin", "policy", "legal", "about", "explore", "home")

    /** Query parameters that name the recipient; everything else in a query is tracking. */
    private val RECIPIENT = setOf("hosted_button_id", "business", "cmd", "token", "u", "plan")

    private const val NEWEST = 10
    private const val MIN_EPISODES = 3
    private const val MAX_LINKS = 5

    /** [notes]: the episodes' notes, newest first. */
    fun of(tags: List<SupportLink>, channel: List<String?>, notes: List<String?>): List<SupportLink> {
        val said = tags.mapNotNull { t ->
            t.url.trim().takeIf { it.startsWith("http", ignoreCase = true) && host(it).contains('.') }
                ?.let { SupportLink(it, t.title?.trim()?.ifEmpty { null }) }
        }
        val newest = notes.take(NEWEST).map { found(it).distinctBy(::key) }
        val needed = maxOf(MIN_EPISODES, (newest.size + 1) / 2)
        val usual = newest.flatten().groupBy(::key).values.filter { it.size >= needed }.map { it.first() }
        return (said + channel.flatMap(::found) + usual).distinctBy(::key).take(MAX_LINKS)
    }

    private fun found(text: String?): List<SupportLink> = URL.findAll(text.orEmpty().replace(AMPERSAND, "&"))
        .map { it.value.trimEnd('.', ',', ';', ':', '!', '?', '*', '_') }
        .filter { service(it)?.let { s -> givesTo(it, s) } == true }
        .map { SupportLink(clean(it)) }
        .toList()

    private fun givesTo(url: String, service: Service): Boolean {
        val first = path(url).split('/').firstOrNull { it.isNotEmpty() }?.lowercase()
        return (service.ownHost || first != null) && first !in ELSEWHERE
    }

    /** Without tracking parameters and fragment. */
    private fun clean(url: String): String {
        val query = url.substringBefore('#').substringAfter('?', "").split('&')
            .filter { it.substringBefore('=').lowercase() in RECIPIENT }
        return url.substringBefore('#').substringBefore('?') +
            if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
    }

    /** The same page whether written with www, https, a slash at the end or tracking. */
    private fun key(link: SupportLink): String =
        (host(link.url) + path(link.url).trimEnd('/')).lowercase() + "?" + clean(link.url).substringAfter('?', "")

    internal fun service(url: String): Service? {
        val host = host(url)
        return SERVICES.firstOrNull { s -> s.hosts.any { host == it || host.endsWith(".$it") } }
    }

    internal fun host(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?')
        .substringBefore('#').substringAfter('@').substringBefore(':').lowercase().removePrefix("www.")

    private fun path(url: String): String =
        url.substringAfter("://").substringBefore('#').substringBefore('?').let { "/" + it.substringAfter('/', "") }

    fun encode(links: List<SupportLink>): String? = links.takeIf { it.isNotEmpty() }?.let {
        buildJsonArray {
            it.forEach { link ->
                addJsonObject {
                    put("url", link.url)
                    link.title?.let { t -> put("title", t) }
                }
            }
        }.toString()
    }

    fun decode(json: String?): List<SupportLink> = try {
        (json?.let(Json::parseToJsonElement) as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { o ->
            o.string("url")?.let { SupportLink(it, o.string("title")) }
        }
    } catch (_: SerializationException) {
        emptyList()
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
