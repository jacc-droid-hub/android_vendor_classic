package org.apache.commons.io;

import java.nio.charset.Charset;

/** For commons-net: see IOUtils */
public class Charsets {

    public static Charset toCharset(Charset charset) {
        return charset == null ? Charset.defaultCharset() : charset;
    }

    public static Charset toCharset(String name) {
        return name == null ? Charset.defaultCharset() : Charset.forName(name);
    }
}
