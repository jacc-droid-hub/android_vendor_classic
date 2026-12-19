# SMB client libraries

Prebuilt from Maven Central (repo1.maven.org), checked against its SHA-1 sums:

| Jar | Project | Licence |
|---|---|---|
| `smbj-0.11.5.jar` | https://github.com/hierynomus/smbj | Apache 2.0 |
| `asn-one-0.6.0.jar` | https://github.com/hierynomus/asn-one | Apache 2.0 |
| `mbassador-1.3.0.jar` | https://github.com/bennidi/mbassador | MIT |

smbj 0.11.5 is the version MaterialFiles uses: later versions broke guest (anonymous)
logins. smbj also needs BouncyCastle and slf4j, which come from the Android tree
(`bouncycastle-unbundled`, `slf4j-jdk14`).
