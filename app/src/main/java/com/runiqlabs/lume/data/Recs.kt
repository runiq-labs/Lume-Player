package com.runiqlabs.lume.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Um item recomendado: um filme ou uma série que existe na sua lista. */
sealed interface Rec {
    val key: String
    data class M(val movie: Movie) : Rec { override val key = movie.key }
    data class S(val series: Series) : Rec { override val key = series.key }
}

/** "Você pode gostar": só recomenda o que dá para assistir na sua lista. */
object Recs {
    private val cache = HashMap<String, List<Rec>>()

    private class Index(lib: Lib) {
        val movieByTmdb = lib.movies.filter { it.tmdbId != null }.associateBy { it.tmdbId!! }
        val movieByTitleYear = lib.movies.associateBy { "${it.sortKey}|${it.year ?: ""}" }
        val movieByTitle = lib.movies.associateBy { it.sortKey }
        val seriesByTmdb = lib.series.filter { it.tmdbId != null }.associateBy { it.tmdbId!! }
        val seriesByTitle = lib.series.associateBy { it.sortKey }
    }

    private var index: Index? = null
    private var indexFor: Lib? = null

    private fun index(lib: Lib): Index {
        if (indexFor !== lib) { index = Index(lib); indexFor = lib; cache.clear() }
        return index!!
    }

    private fun match(ix: Index, r: Tmdb.Ref): Rec? {
        val k = Catalog.norm(r.title)
        return if (r.kind == "movie") {
            (ix.movieByTmdb[r.id] ?: ix.movieByTitleYear["$k|${r.year ?: ""}"] ?: ix.movieByTitle[k])?.let { Rec.M(it) }
        } else {
            (ix.seriesByTmdb[r.id] ?: ix.seriesByTitle[k])?.let { Rec.S(it) }
        }
    }

    suspend fun forMovie(lib: Lib, m: Movie): List<Rec> {
        cache[m.key]?.let { return it }
        val related = Tmdb.related("movie", m.tmdbId, m.title, m.year)
        val list = withContext(Dispatchers.Default) {
            val ix = index(lib)
            val found = related.mapNotNull { match(ix, it) }.filter { it.key != m.key }.distinctBy { it.key }
            val fill = if (found.size >= 8) emptyList() else
                lib.moviesByCat[m.categoryId ?: ""].orEmpty().asSequence()
                    .filter { it.id != m.id }
                    .sortedWith(compareByDescending<Movie> { it.year ?: 0 }.thenByDescending { it.added })
                    .take(16).map { Rec.M(it) }.toList()
            (found + fill).distinctBy { it.key }.take(16)
        }
        cache[m.key] = list
        return list
    }

    suspend fun forSeries(lib: Lib, s: Series): List<Rec> {
        cache[s.key]?.let { return it }
        val related = Tmdb.related("tv", s.tmdbId, s.title, s.year)
        val list = withContext(Dispatchers.Default) {
            val ix = index(lib)
            val found = related.mapNotNull { match(ix, it) }.filter { it.key != s.key }.distinctBy { it.key }
            val fill = if (found.size >= 8) emptyList() else
                lib.seriesByCat[s.categoryId ?: ""].orEmpty().asSequence()
                    .filter { it.id != s.id }.take(16).map { Rec.S(it) }.toList()
            (found + fill).distinctBy { it.key }.take(16)
        }
        cache[s.key] = list
        return list
    }
}
