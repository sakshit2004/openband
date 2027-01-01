package com.openband.app.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal enum class Op { LATEST, COMPARE, AVERAGE, TREND, HIGHEST, LOWEST, RELATE, PATTERNS, ENTRIES, /** One of [Score], named in [Query.series]. */ SCORE }

/** One calculation. [days] is the period length and [ago] how many days before today it ends. */
internal data class Query(val op: Op, val series: String, val with: String? = null, val days: Int = 7, val ago: Int = 0)

internal data class QueryPlan(val items: List<Query>) {
    companion object {
        const val MAX_ITEMS = 8

        /** Reads a model's plan. Anything unknown or malformed is dropped, never guessed at. */
        /** @param habits ids of the person's habits */
        fun parse(items: JsonArray?, habits: List<String> = emptyList()): QueryPlan = QueryPlan(items.orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            fun int(k: String) = (o[k] as? JsonPrimitive)?.intOrNull
            Score.of(text("series"))?.let { return@mapNotNull Query(Op.SCORE, it.id) }
            val op = Op.entries.find { it.name.equals(text("op"), ignoreCase = true) } ?: return@mapNotNull null
            val series = text("series")?.takeIf { it in IDS || it in habits }
            val with = text("with")?.takeIf { it in IDS || it in habits }
            if ((series == null && op != Op.ENTRIES) || (op == Op.RELATE && with == null)) return@mapNotNull null
            Query(op, series.orEmpty(), with, (int("days") ?: 7).coerceIn(1, 365), (int("ago") ?: 0).coerceIn(0, 730))
        }.take(MAX_ITEMS))

        val IDS = (Series.measured + Series.journal + Series.entered).map { it.id }
        val ALL_IDS = IDS + Score.entries.map { it.id }
    }
}

/** Finds what a question is about on the phone, without a model. */
internal object LocalPlanner {

    fun mentioned(question: String, habits: List<Series> = emptyList()): List<Series> {
        var text = " " + question.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
        val hits = mutableListOf<Pair<Int, Series>>()
        val words = (Series.measured + Series.journal + Series.entered + habits).flatMap { s ->
            s.words.map { w -> w.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() to s }
        }.filter { it.first.isNotEmpty() }.groupBy({ it.first }, { it.second })
        // Longest first, so "heart rate variability" is not also read as "heart rate".
        for ((w, series) in words.entries.sortedByDescending { it.key.length }.map { it.key to it.value }) {
            val at = text.indexOf(" $w ")
            if (at < 0) continue
            series.forEach { hits += at to it }
            while (" $w " in text) text = text.replace(" $w ", " " + "_".repeat(w.length) + " ")
        }
        return hits.sortedBy { it.first }.map { it.second }.distinctBy { it.id }
    }

    fun plan(question: String, habits: List<Series> = emptyList()): QueryPlan {
        val q = question.lowercase()
        Score.mentioned(question).takeIf { it.isNotEmpty() }?.let { s -> return QueryPlan(s.take(3).map { Query(Op.SCORE, it.id) }) }
        val found = mentioned(question, habits)
        val days = when {
            Regex("\\byear\\b").containsMatchIn(q) -> 365
            Regex("\\bmonth\\b").containsMatchIn(q) -> 30
            Regex("\\b(today|yesterday|last night|this morning)\\b").containsMatchIn(q) -> 1
            else -> Regex("\\b(\\d{1,3}) days?\\b").find(q)?.groupValues?.get(1)?.toInt()?.coerceIn(1, 365) ?: 7
        }
        if (Regex("\\b(journal|logged|log|eat|ate|eaten|did i do)\\b").containsMatchIn(q)) {
            return QueryPlan(listOf(Query(Op.ENTRIES, "", days = days, ago = if ("yesterday" in q) 1 else 0)))
        }
        if (found.isEmpty()) return overview
        if (found.size >= 2 && RELATION.containsMatchIn(q)) {
            val (outcomes, others) = found.partition { it.isRating }
            val (x, y) = if (others.isNotEmpty() && outcomes.isNotEmpty()) others[0] to outcomes[0] else found[0] to found[1]
            return QueryPlan(listOf(Query(Op.RELATE, x.id, y.id)))
        }
        if (found.size == 1 && RELATION.containsMatchIn(q)) {
            val s = found[0].id
            return QueryPlan(listOf(Query(Op.COMPARE, s), Query(Op.PATTERNS, s)))
        }
        val op = when {
            Regex("\\b(highest|best|most|max|maximum|latest)\\b").containsMatchIn(q) -> Op.HIGHEST
            Regex("\\b(lowest|worst|least|min|minimum|earliest)\\b").containsMatchIn(q) -> Op.LOWEST
            Regex("\\b(trend|trending|changed|changing|improving|getting|progress)\\b").containsMatchIn(q) -> Op.TREND
            Regex("\\b(average|typical|usually|week|month|year|days)\\b").containsMatchIn(q) -> Op.AVERAGE
            else -> null
        }
        val yesterday = if ("yesterday" in q) 1 else 0
        return QueryPlan(found.take(3).flatMap { s ->
            if (op == null) listOf(Query(Op.LATEST, s.id, ago = yesterday), Query(Op.COMPARE, s.id, ago = yesterday))
            else listOf(Query(op, s.id, days = if (op == Op.TREND) days.coerceAtLeast(7) else days))
        }.take(QueryPlan.MAX_ITEMS))
    }

    private val RELATION = Regex("\\b(affects?|affected|link|linked|relate|related|relationship|correlat\\w*|impacts?|influences?|because|why|when i|after|depends?|connection|helps?|hurts?|what makes)\\b")
    private val overview = QueryPlan(listOf(Query(Op.COMPARE, "sleep"), Query(Op.COMPARE, "resting_hr"), Query(Op.COMPARE, "hrv"), Query(Op.LATEST, "recovery")))
}
