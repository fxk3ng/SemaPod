/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed

import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/**
 * Real-world feeds (PLAN S1-02), fetched by tools/feeds/fetch_feed_fixtures.py into the git-ignored
 * testdata/feeds/real/. Each feed is checked against counts from Python's strict ElementTree, an independent
 * parser. Skips (passes) when the fixtures are absent, e.g. in CI.
 */
class RealFeedsTest {
    private val dir = System.getProperty("semapod.realFeeds")?.let(::File)

    @Test
    fun realFeedsMatchTheElementTreeOracle() {
        val feeds = dir?.listFiles { f -> f.extension == "xml" }?.sortedBy { it.name }.orEmpty()
        if (feeds.isEmpty()) {
            println("RealFeedsTest: no fixtures in $dir; run tools/feeds/fetch_feed_fixtures.py")
            return
        }
        val failures = feeds.flatMap { check(it) }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun check(xml: File): List<String> {
        val oracle = Properties().apply { File(xml.path.removeSuffix(".xml") + ".properties").reader().use(::load) }
        if (oracle.getProperty("strictParseError") != null) return emptyList() // nothing independent to compare
        val (result, took) = measureTimedValue { FeedParser.parse(xml.readBytes()) }
        val eps = result.feed.episodes
        val name = xml.nameWithoutExtension
        println("RealFeedsTest: %-18s %5d episodes in %s".format(name, eps.size, took))

        fun n(key: String) = oracle.getProperty(key).toLong()
        val actual = mapOf(
            "title" to result.feed.title,
            "episodes" to eps.size.toLong(),
            "withMedia" to eps.count { it.enclosure != null }.toLong(),
            "withPubDate" to eps.count { it.pubDateEpochMs != null }.toLong(),
            "withDuration" to eps.count { it.durationSeconds != null }.toLong(),
            "uniqueGuids" to eps.mapNotNull { it.guid }.toSet().size.toLong(),
            "transcripts" to eps.sumOf { it.transcripts.size }.toLong(),
            "chapters" to eps.count { it.chapters != null }.toLong(),
            "itemPersons" to eps.sumOf { it.persons.size }.toLong(),
        )
        val expected = actual.mapValues { (k, _) -> if (k == "title") oracle.getProperty(k) else n(k) }
        val mismatches = actual.filter { (k, v) -> expected[k] != v }
            .map { (k, v) -> "$name.$k: expected ${expected[k]}, got $v" }
        // Checksum over all item dates; only meaningful if Python parsed every one of them.
        val dateSum = eps.sumOf { (it.pubDateEpochMs ?: 0) / 1000 }
        val dateMismatch = n("pubDatesPythonParsed") == n("withPubDate") && dateSum != n("pubDateSumSeconds")
        val dateError = "$name.pubDateSumSeconds: expected ${n("pubDateSumSeconds")}, got $dateSum"
        return mismatches + listOfNotNull(dateError.takeIf { dateMismatch })
    }
}
