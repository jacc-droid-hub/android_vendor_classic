# SSH library

`jsch-2.28.9.jar`: the maintained JSch (https://github.com/mwiede/jsch), BSD-style licences (the
`LICENSE` files here), from Maven Central (`com.github.mwiede:jsch`). Used for SFTP network shares.

The jar here is trimmed with `../commons-net/strip-jar.py` (see there why): without the variants
for newer Java versions, which Android 10 can't use. The code itself is unchanged. To redo it:
`python3 ../commons-net/strip-jar.py original.jar jsch-2.28.9.jar com/jcraft/`.

Ed25519, X25519 and ChaCha20 don't work: JSch needs Bouncy Castle for them, and Android 10's copy
has them removed. A normal OpenSSH server also offers the NIST curves, RSA keys and AES, which do.
