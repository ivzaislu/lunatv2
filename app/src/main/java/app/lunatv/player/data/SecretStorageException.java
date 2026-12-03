package app.lunatv.player.data;

/** Deliberately sanitized; no provider secret, ciphertext, or platform exception in the message. */
public final class SecretStorageException extends IllegalStateException {
    public SecretStorageException(){super("Protected storage unavailable or damaged");}
}
