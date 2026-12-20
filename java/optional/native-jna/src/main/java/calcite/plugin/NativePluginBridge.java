package calcite.plugin;

import com.sun.jna.CallbackProxy;
import com.sun.jna.CallbackReference;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Trusted, in-process native calcite_v1 adapter for 64-bit little-endian hosts.
 * Opening a library executes its constructors. Native code has full process access and
 * cannot be interrupted safely by this adapter. Only operator-approved binaries may be opened.
 */
public final class NativePluginBridge implements CalciteV1PluginRuntime.Module {
    private static final int MAX_TRANSFER = 16 * 1024 * 1024;
    private static final int BAD_ARGUMENT = -1;
    // The SDK stores its table globally and plugins may retain it or run threads.
    // Keep mappings, callbacks and tables alive until process exit, including failed binds.
    private static final Map<Path, NativePluginBridge> PINNED = new HashMap<>();
    private record Invocation(CalciteV1Core core, Pointer host) {}
    private static final ThreadLocal<Invocation> CURRENT = new ThreadLocal<>();
    private static final List<Signature> SIGNATURES = signatures();
    private record Field(String type, String name) {}
    private record Signature(String name, List<Field> fields) {}
    private record Transfer(Pointer pointer, int offset, int length, boolean writable) {}

    private final NativeLibrary library;
    private final Memory table;
    private final List<CallbackProxy> callbacks = new ArrayList<>();
    private final Function abi, bind, load, call, unload;
    private boolean closed;

    /** Trust must be established by the operator before this method is called. */
    public static NativePluginBridge open(Path path, boolean trusted, long features) throws IOException {
        if (!trusted) throw new IOException("native plugins require explicit operator trust");
        if (Native.POINTER_SIZE != 8 || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN)
            throw new IOException("native plugin adapter requires a 64-bit little-endian host");
        Path real = path.toRealPath();
        synchronized (PINNED) {
            if (PINNED.containsKey(real)) throw new IOException("native library already mapped: " + real);
            NativePluginBridge bridge = new NativePluginBridge(real, features);
            PINNED.put(real, bridge);
            return bridge;
        }
    }

    private NativePluginBridge(Path path, long features) throws IOException {
        try {
            library = NativeLibrary.getInstance(path.toString());
            // Calx libraries need runtime initialization and fuel accounting unavailable here.
            if (optional("calx_plugin_info") != null)
                throw new IOException("Calx native runtime initialization is unsupported");
            abi = library.getFunction("calcite_v1_plugin_abi");
            bind = library.getFunction("calcite_v1_bind");
            load = library.getFunction("calcite_v1_on_load");
            call = library.getFunction("calcite_v1_on_call");
            unload = optional("calcite_v1_on_unload");
            table = new Memory(32L + 8L * SIGNATURES.size());
            table.clear();
            table.setInt(0, 1);
            table.setInt(4, 1);
            table.setInt(8, (int) table.size());
            table.setInt(12, SIGNATURES.size());
            table.setLong(16, features);
            table.setPointer(24, table);
            for (int i = 0; i < SIGNATURES.size(); i++) {
                CallbackProxy callback = new HostCallback(i, SIGNATURES.get(i), table);
                callbacks.add(callback);
                table.setPointer(32L + 8L * i, CallbackReference.getFunctionPointer(callback));
            }
        } catch (UnsatisfiedLinkError | RuntimeException e) {
            throw new IOException("cannot open native plugin: " + path, e);
        }
    }

    private Function optional(String name) {
        try { return library.getFunction(name); }
        catch (UnsatisfiedLinkError missing) { return null; }
    }

    @Override public int abiVersion() { requireOpen(); return abi.invokeInt(new Object[0]); }
    @Override public boolean bind() {
        requireOpen();
        return bind.invokeInt(new Object[]{table}) >>> 16 == 1;
    }
    @Override public int onLoad(CalciteV1.ContextToken token, CalciteV1Core core) {
        return invoke(load, token, core, token.raw());
    }
    @Override public int onCall(CalciteV1.ContextToken token, int kind, long target, int length, CalciteV1Core core) {
        return invoke(call, token, core, token.raw(), kind, target, length);
    }
    @Override public int onUnload(CalciteV1.ContextToken token, CalciteV1Core core) {
        requireOpen();
        return unload == null ? 0 : invoke(unload, token, core, token.raw());
    }
    private int invoke(Function function, CalciteV1.ContextToken token, CalciteV1Core core, Object... args) {
        requireOpen();
        if (CURRENT.get() != null) throw new IllegalStateException("nested native invocation");
        CURRENT.set(new Invocation(core, table));
        try { return function.invokeInt(args); }
        finally { CURRENT.remove(); }
    }
    private void requireOpen() {
        if (closed) throw new IllegalStateException("native plugin is closed");
    }
    @Override public void close() { closed = true; }

    private static List<Signature> signatures() {
        try (var stream = NativePluginBridge.class.getResourceAsStream("native-v1-signatures.txt")) {
            if (stream == null) throw new IOException("missing native ABI signatures");
            var rows = new ArrayList<Signature>();
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    String[] words = line.split(" ");
                    var fields = new ArrayList<Field>();
                    for (int i = 1; i < words.length; i++) {
                        String[] pair = words[i].split(":", 2);
                        fields.add(new Field(pair[0], pair[1]));
                    }
                    rows.add(new Signature(words[0], List.copyOf(fields)));
                }
            }
            if (rows.size() != 205) throw new IOException("invalid native ABI signature count");
            return List.copyOf(rows);
        } catch (IOException e) { throw new ExceptionInInitializerError(e); }
    }

    private static final class HostCallback implements CallbackProxy {
        private final int id;
        private final List<Field> fields;
        private final Pointer host;
        private final Class<?>[] types;
        HostCallback(int id, Signature signature, Pointer host) {
            this.id = id;
            this.fields = signature.fields();
            this.host = host;
            types = new Class<?>[fields.size() + 2];
            types[0] = Pointer.class;
            types[1] = long.class;
            for (int i = 0; i < fields.size(); i++) types[i + 2] = switch (fields.get(i).type()) {
                case "uint32_t", "int32_t" -> int.class;
                case "uint64_t", "int64_t", "size_t" -> long.class;
                case "float" -> float.class;
                case "double" -> double.class;
                default -> {
                    if (!fields.get(i).type().endsWith("*"))
                        throw new IllegalArgumentException("unknown ABI type " + fields.get(i).type());
                    yield Pointer.class;
                }
            };
        }
        @Override public Class<?>[] getParameterTypes() { return types.clone(); }
        @Override public Class<?> getReturnType() { return int.class; }
        @Override public Object callback(Object[] values) {
            Invocation invocation = CURRENT.get();
            if (invocation == null || !host.equals(invocation.host()) || !host.equals(values[0]))
                return CalciteV1.STALE_CONTEXT;
            try {
                var args = new long[fields.size()];
                var transfers = new ArrayList<Transfer>();
                int total = 8;
                for (int i = 0; i < fields.size(); i++) {
                    Field field = fields.get(i);
                    Object value = values[i + 2];
                    if (field.type().endsWith("*")) {
                        Pointer ptr = (Pointer) value;
                        long length;
                        if (i + 1 < fields.size() && fields.get(i + 1).type().equals("size_t"))
                            length = (Long) values[i + 3];
                        else length = switch (field.type()) {
                            case "uint32_t*", "int32_t*" -> 4;
                            case "uint64_t*", "int64_t*", "double*" -> 8;
                            default -> throw new IllegalArgumentException("unbounded pointer");
                        };
                        if (ptr == null) {
                            if (length != 0) return BAD_ARGUMENT;
                            args[i] = 0;
                            continue;
                        }
                        if (length < 0 || length > MAX_TRANSFER || length > MAX_TRANSFER - total)
                            return BAD_ARGUMENT;
                        args[i] = total;
                        transfers.add(new Transfer(ptr, total, (int) length, !field.type().startsWith("const")));
                        // Read writable buffers too, preserving bytes the host does not modify.
                        total += Math.max(1, (int) length);
                    } else if (value instanceof Float f) args[i] = Integer.toUnsignedLong(Float.floatToRawIntBits(f));
                    else if (value instanceof Double d) args[i] = Double.doubleToRawLongBits(d);
                    else if (value instanceof Integer n) args[i] = Integer.toUnsignedLong(n);
                    else args[i] = (Long) value;
                }
                byte[] memory = new byte[total];
                for (Transfer t : transfers)
                    if (t.length() > 0) t.pointer().read(0, memory, t.offset(), t.length());
                int result = invocation.core().dispatch(id, new CalciteV1.ContextToken((Long) values[1]), memory, args);
                if (result >= 0) for (Transfer t : transfers)
                    if (t.writable() && t.length() > 0) t.pointer().write(0, memory, t.offset(), t.length());
                return result;
            } catch (RuntimeException failure) {
                return BAD_ARGUMENT;
            }
        }
    }
}
