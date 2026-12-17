package com.hapiptube.app.data.download

import android.content.Context

/**
 * "الرائج في مصر" categories (Batch 6). YouTube retired its global Trending page in July 2025, so the home list is built from
 * searches run with Egypt as the content country (the app sets that at start). The queries are an editorial choice: edit them
 * here, nothing else depends on the wording.
 */
object TrendingCategories {
    data class Category(val id: String, val label: String, val query: String)

    /** Shown when no category is picked. */
    val GENERAL = Category("general", "الكل", "ترند مصر اليوم")

    val ALL: List<Category> = listOf(
        Category("news", "أخبار", "أخبار مصر اليوم"),
        Category("sports", "رياضة", "ملخص مباريات اليوم الدوري المصري"),
        Category("music", "موسيقى", "أغاني مصرية جديدة"),
        Category("games", "ألعاب", "جيمنج عربي جديد"),
        Category("movies", "أفلام ومسلسلات", "مسلسلات وأفلام مصرية"),
        Category("comedy", "كوميديا", "كوميديا مصرية مضحكة"),
        Category("food", "طبخ", "وصفات أكل مصري"),
        Category("tech", "تقنية", "مراجعة موبايل جديد بالعربي"),
        Category("kids", "أطفال", "كرتون أطفال عربي"),
        Category("religion", "قرآن ودروس", "قرآن كريم ودروس دينية")
    )

    private const val PREFS = "trending_prefs"
    private fun p(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Ids the user picked; empty = the general list. Unknown ids (from an older version) are ignored. */
    fun selected(context: Context): Set<String> {
        val known = ALL.map { it.id }.toSet()
        return (p(context).getStringSet("selected", emptySet()) ?: emptySet()).filter { it in known }.toSet()
    }

    fun setSelected(context: Context, ids: Set<String>) {
        // getStringSet's result must never be edited in place, so a fresh set is stored.
        p(context).edit().putStringSet("selected", ids.toSet()).apply()
    }

    /** The categories to fetch for [ids]: the picked ones in display order, or just [GENERAL] when nothing is picked. */
    fun toFetch(ids: Set<String>): List<Category> = ALL.filter { it.id in ids }.ifEmpty { listOf(GENERAL) }

    /** Round-robin merge (first of each list, then second of each...) without repeats, so every picked category is visible near the top. */
    fun <T> interleave(lists: List<List<T>>, key: (T) -> Any): List<T> {
        val out = ArrayList<T>()
        val seen = HashSet<Any>()
        var i = 0
        while (lists.any { i < it.size }) {
            for (l in lists) if (i < l.size && seen.add(key(l[i]))) out.add(l[i])
            i++
        }
        return out
    }
}
