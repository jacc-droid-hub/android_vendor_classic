package org.apache.commons.io.output;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** For commons-net, which counts the bytes in afterWrite(): see IOUtils */
public class ProxyOutputStream extends FilterOutputStream {

    public ProxyOutputStream(OutputStream out) {
        super(out);
    }

    protected void afterWrite(int n) throws IOException {
    }

    @Override
    public void write(int b) throws IOException {
        out.write(b);
        afterWrite(1);
    }

    @Override
    public void write(byte[] b) throws IOException {
        write(b, 0, b.length);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        out.write(b, off, len);
        afterWrite(len);
    }
}
