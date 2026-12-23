package org.apache.commons.io.output;

import java.io.FilterWriter;
import java.io.IOException;
import java.io.Writer;

/** For commons-net, which counts the characters in afterWrite(): see IOUtils */
public class ProxyWriter extends FilterWriter {

    public ProxyWriter(Writer out) {
        super(out);
    }

    protected void afterWrite(int n) throws IOException {
    }

    @Override
    public void write(int c) throws IOException {
        out.write(c);
        afterWrite(1);
    }

    @Override
    public void write(char[] c, int off, int len) throws IOException {
        out.write(c, off, len);
        afterWrite(len);
    }

    @Override
    public void write(String s, int off, int len) throws IOException {
        out.write(s, off, len);
        afterWrite(len);
    }
}
