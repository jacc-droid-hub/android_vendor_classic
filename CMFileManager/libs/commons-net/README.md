# FTP client library

`commons-net-3.13.0.jar`: Apache Commons Net (https://commons.apache.org/net), Apache 2.0,
from Maven Central (repo1.maven.org). Used for FTP and FTPS network shares.

The jar here is trimmed with `strip-jar.py`: only the FTP, io and util packages, and no
`MethodParameters` attributes, which crash the R8 in Android 10 when a parameter has no name (newer
javac writes them that way). The code itself is unchanged. To redo it from the original jar:
`python3 strip-jar.py original.jar commons-net-3.13.0.jar`.

It calls a few helpers from commons-io, which `src/org/apache/commons/io` provides.

SFTP uses `../jsch`. WebDAV needs no library (it uses Android's HTTP client), the FTP server is the app's own, and
archives use the tree's `apache-commons-compress`.
