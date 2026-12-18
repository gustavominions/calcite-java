package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Opt-in minimal Mojang authority adapter; never treats transport failure as an offline profile. */
public final class MojangSessionVerifier implements LoginConfigurationSession.SessionVerifier, AutoCloseable {
    static final int MAX_BODY = 128 * 1024;
    private final Duration timeout;
    private final HttpClient client;

    public MojangSessionVerifier(Duration timeout) {
        this.timeout = Objects.requireNonNull(timeout);
        if (timeout.compareTo(Duration.ofMillis(1)) < 0 || timeout.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("session service timeout must be between 1 ms and 30 s");
        }
        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override public Optional<LoginPackets.Profile> verify(String loginName, String digest, InetAddress ip) throws IOException {
        if (!LoginConfigurationSession.validName(loginName)) throw new IllegalArgumentException("invalid login username");
        var request = HttpRequest.newBuilder(SessionCrypto.hasJoinedUri(loginName, digest, ip)).timeout(timeout)
                .header("Accept", "application/json").GET().build();
        var transaction = client.sendAsync(request, ignored -> new BoundedBody());
        try {
            var result = transaction.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return interpret(result.statusCode(), result.body(), loginName);
        } catch (TimeoutException deadline) {
            transaction.cancel(true);
            throw new HttpTimeoutException("Mojang session verification deadline exceeded");
        } catch (InterruptedException interrupted) {
            transaction.cancel(true);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Mojang session verification interrupted");
        } catch (ExecutionException unavailable) {
            throw new IOException("Mojang session service error", unavailable.getCause());
        }
    }

    @Override public void close() { client.shutdownNow(); }

    static Optional<LoginPackets.Profile> interpret(int status, byte[] body, String login) throws IOException {
        if (status >= 500 || status == 429) throw new IOException("Mojang session service unavailable");
        if (status != 200 || body.length == 0) return Optional.empty();
        if (body.length > MAX_BODY) throw new IOException("Mojang session response over budget");
        try {
            String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();
            Object root = new Json(json).parse();
            if (!(root instanceof Map<?, ?> fields) || !(fields.get("id") instanceof String rawId)) return Optional.empty();
            if (!rawId.matches("(?i)([0-9a-f]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})")) return Optional.empty();
            String id = rawId.indexOf('-') >= 0 ? rawId : rawId.substring(0, 8) + '-' + rawId.substring(8, 12)
                    + '-' + rawId.substring(12, 16) + '-' + rawId.substring(16, 20) + '-' + rawId.substring(20);
            Object returnedName = fields.get("name");
            if (returnedName != null && (!(returnedName instanceof String returned) || !returned.equalsIgnoreCase(login))) {
                return Optional.empty();
            }
            if (fields.get("profileActions") != null && !(fields.get("profileActions") instanceof List<?>)) {
                return Optional.empty();
            }
            var orderedProperties = new ArrayList<LoginPackets.Property>();
            Object properties = fields.get("properties");
            if (properties instanceof List<?> entries) {
                for (Object entry : entries) {
                    if (!(entry instanceof Map<?, ?> property)) continue;
                    if (!(property.get("name") instanceof String name) || !(property.get("value") instanceof String value)) {
                        return Optional.empty();
                    }
                    Object sig = property.get("signature");
                    if (sig != null && !(sig instanceof String)) return Optional.empty();
                    checkedProperty(orderedProperties, name, value, (String) sig);
                }
            } else if (properties instanceof Map<?, ?> legacy) {
                for (var field : legacy.entrySet()) {
                    if (!(field.getValue() instanceof List<?> values)) continue;
                    for (Object value : values) {
                        if (!(value instanceof String s)) return Optional.empty();
                        checkedProperty(orderedProperties, (String) field.getKey(), s, null);
                    }
                }
            } else if (properties != null) return Optional.empty();
            return Optional.of(new LoginPackets.Profile(UUID.fromString(id), login, orderedProperties));
        } catch (java.nio.charset.CharacterCodingException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static void checkedProperty(List<LoginPackets.Property> out, String name, String value, String signature) {
        if (out.size() >= 16 || name.length() > 64 || value.length() > 32767 ||
                (signature != null && signature.length() > 1024)) throw new IllegalArgumentException("invalid profile property");
        out.add(new LoginPackets.Property(name, value, signature));
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private Flow.Subscription transport;
        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            transport = subscription;
            subscription.request(1);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > MAX_BODY - body.size()) {
                    transport.cancel();
                    result.completeExceptionally(new IOException("Mojang session response over budget"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                body.writeBytes(chunk);
            }
            transport.request(1);
        }
        @Override public void onError(Throwable error) { result.completeExceptionally(error); }
        @Override public void onComplete() { result.complete(body.toByteArray()); }
    }

    /** Strict JSON syntax with bounded depth/token count; unknown profile fields are parsed and ignored. */
    private static final class Json {
        private static final Object OTHER_PRIMITIVE = new Object();
        private final String source;
        private int p, tokens;
        Json(String source) { this.source = source; }
        Object parse() {
            Object value = value(0);
            ws();
            if (p != source.length()) throw invalid();
            return value;
        }
        private Object value(int depth) {
            ws();
            if (depth > 32 || ++tokens > 4096 || p == source.length()) throw invalid();
            return switch (source.charAt(p)) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 'n' -> token("null", null);
                case 't' -> token("true", OTHER_PRIMITIVE);
                case 'f' -> token("false", OTHER_PRIMITIVE);
                default -> number();
            };
        }
        private Map<String, Object> object(int depth) {
            p++;
            ws();
            var fields = new LinkedHashMap<String, Object>();
            if (eat('}')) return fields;
            do {
                ws();
                String key = string();
                ws();
                if (!eat(':') || fields.containsKey(key)) throw invalid();
                fields.put(key, value(depth + 1));
                ws();
            } while (eat(','));
            if (!eat('}')) throw invalid();
            return fields;
        }
        private List<Object> array(int depth) {
            p++;
            ws();
            var values = new ArrayList<>();
            if (eat(']')) return values;
            do {
                values.add(value(depth + 1));
                ws();
            } while (eat(','));
            if (!eat(']')) throw invalid();
            return values;
        }
        private Object number() {
            eat('-');
            if (!eat('0')) digits();
            if (eat('.')) digits();
            if (eat('e') || eat('E')) {
                if (!eat('+')) eat('-');
                digits();
            }
            return OTHER_PRIMITIVE;
        }
        private void digits() {
            int start = p;
            while (p < source.length() && source.charAt(p) >= '0' && source.charAt(p) <= '9') p++;
            if (p == start) throw invalid();
        }
        private String string() {
            if (!eat('"')) throw invalid();
            var decoded = new StringBuilder();
            while (p < source.length()) {
                char c = source.charAt(p++);
                if (c == '"') return decoded.toString();
                if (c < ' ') throw invalid();
                if (c != '\\') { decoded.append(c); continue; }
                if (p >= source.length()) throw invalid();
                decoded.append(switch (source.charAt(p++)) {
                    case '"' -> '"';
                    case '\\' -> '\\';
                    case '/' -> '/';
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case 'u' -> unicode();
                    default -> throw invalid();
                });
            }
            throw invalid();
        }
        private char unicode() {
            if (p > source.length() - 4) throw invalid();
            int value = 0;
            for (int i = 0; i < 4; i++) {
                char c = source.charAt(p++);
                int hex = c < 128 ? Character.digit(c, 16) : -1;
                if (hex < 0) throw invalid();
                value = (value << 4) | hex;
            }
            return (char) value;
        }
        private Object token(String token, Object value) {
            if (!source.startsWith(token, p)) throw invalid();
            p += token.length();
            return value;
        }
        private boolean eat(char c) {
            if (p >= source.length() || source.charAt(p) != c) return false;
            p++;
            return true;
        }
        private void ws() {
            while (p < source.length()) {
                char c = source.charAt(p);
                if (c != ' ' && c != '\n' && c != '\r' && c != '\t') return;
                p++;
            }
        }
        private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid session JSON"); }
    }
}
