package app.lunatv.player.data;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** JSON backup text must not contain a literal NUL, which JSONTokener also uses for EOF. */
final class BackupJsonText {
    private BackupJsonText() {}

    static String decode(byte[] payload) throws CharacterCodingException {
        for (byte value : payload) {
            if (value == 0) throw new IllegalArgumentException();
        }
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString();
    }
}
