package chicago;

import java.nio.ByteBuffer;
import org.teavm.interop.Async;
import org.teavm.interop.AsyncCallback;
import org.teavm.jso.JSBody;
import org.teavm.jso.JSFunctor;
import org.teavm.jso.JSObject;
import org.teavm.jso.typedarrays.Int8Array;

/** PROTOTYPE. Browser launcher: fetch the baked map, then hand over to the same App.run as desktop. */
public final class WebMain {
    @JSFunctor private interface Got extends JSObject { void run(Int8Array a); }
    public static void main(String[] args) { App.run(ByteBuffer.wrap(fetch("chicago.bin")), WebMain::variant, WebMain::status); }
    @Async private static native byte[] fetch(String url);
    private static void fetch(String url, AsyncCallback<byte[]> cb) { get(url, a -> cb.complete(a.copyToJavaArray())); }
    @JSBody(params = {"u", "f"}, script = "window.fetch(u).then(function(r) { if (!r.ok) throw Error(u + ' ' + r.status); return r.arrayBuffer(); }).then(function(b) { f(new Int8Array(b)); });")
    private static native void get(String u, Got f);
    @JSBody(params = {"c"}, script = "return window.variant | 0;") private static native int variant(int c);
    @JSBody(params = {"s"}, script = "document.getElementById('status').textContent = s;") private static native void status(String s);
}
