package app.lunatv.player.data

import app.lunatv.core.*

/** Both browse and library use the same provider dispatch. */
internal fun movieRepository(source: MovieSource, sources: SourceRepository,
                             titleHint: String? = null): PlayableVodRepository =
    when (source.kind) {
        SourceKind.XTREAM.name -> XtreamMovieRepository(source, sources)
        SourceKind.STALKER.name -> StalkerMovieRepository(source.id, source.revision,
            session = { sources.stalkerMovieSession(source) },
            validate = { sources.checkMovieSource(source) }, titleHint = titleHint)
        else -> throw ProviderException(ProviderFailure.UNSUPPORTED)
    }
