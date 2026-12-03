package app.lunatv.player.data;

import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;

/** Blocking network contract; callers must execute it off the main thread.
 *  Implementations return a complete live catalogue or throw, never a partial replacement.
 *  VOD, portal sessions and link resolution will use additional provider-specific contracts.
 */
public interface SourceClient {
    IptvSource.Type type();
    Playlist fetch(IptvSource source) throws SourceException;
}
