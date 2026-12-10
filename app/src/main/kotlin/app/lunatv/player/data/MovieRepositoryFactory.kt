package app.lunatv.player.data

import app.lunatv.core.*

/** Both browse and library use the same provider dispatch. */
internal fun movieRepository(source: MovieSource, sources: SourceRepository,
                             titleHint: String? = null, categoryHint: String? = null): PlayableVodRepository =
    when (source.kind) {
        SourceKind.XTREAM.name -> XtreamMovieRepository(source, sources)
        SourceKind.STALKER.name -> StalkerMovieRepository(source.id, source.revision,
            session = { sources.stalkerMovieSession(source) },
            validate = { sources.checkMovieSource(source) }, titleHint = titleHint)
        SourceKind.VPORTAL.name -> VPortalMovieRepository(source.id, source.revision,
            session = { sources.vportalVodSession(source, MediaKind.MOVIE) },
            validate = { sources.checkMovieSource(source) }, titleHint = titleHint, categoryHint = categoryHint)
        else -> throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

internal fun seriesRepository(source: MovieSource, sources: SourceRepository,
                              savedSeries: VodItem? = null): PlayableVodRepository =
    when (source.kind) {
        SourceKind.XTREAM.name -> XtreamSeriesRepository(source, sources)
        SourceKind.STALKER.name -> StalkerSeriesRepository(source.id, source.revision,
            session = { sources.stalkerSeriesSession(source) },
            validate = { sources.checkSeriesSource(source) }, savedSeries = savedSeries)
        SourceKind.VPORTAL.name -> VPortalSeriesRepository(source.id, source.revision,
            session = { sources.vportalVodSession(source, MediaKind.SERIES) },
            validate = { sources.checkSeriesSource(source) }, savedSeries = savedSeries)
        else -> throw ProviderException(ProviderFailure.UNSUPPORTED)
    }

/** Mixed navigation only; library restoration continues to use exact media kind factories. */
internal fun movieBrowseRepository(source: MovieSource, sources: SourceRepository): PlayableVodRepository =
    if (source.kind == SourceKind.VPORTAL.name)
        VPortalCatalogRepository(source.id, source.revision,
            session = { sources.vportalVodSession(source, MediaKind.MOVIE) },
            validate = { sources.checkVodSummarySource(source, MediaKind.MOVIE) })
    else movieRepository(source, sources)
