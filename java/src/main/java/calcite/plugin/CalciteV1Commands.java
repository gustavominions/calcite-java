package calcite.plugin;

import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.*;

/**
 * Owner-thread command registrations and invocation-local replies. The supported parsers are
 * scalar Brigadier arguments and bounded ask_server suggestions. Other parsers remain
 * unavailable; no guest can publish a failed load.
 */
public final class CalciteV1Commands {
    private static final int BAD_ARGUMENT = -1, CONFLICT = -12, BAD_LAYOUT = -14, BUDGET = -15;
    private static final int MAX_SPEC = 1_048_576, MAX_REPLY = 1_048_576, MAX_EFFECTS = 8 * 1_048_576;
    private static final int MAX_COMMANDS = 8192;
    private final Thread owner = Thread.currentThread();
    private final CalciteV1PermissionService permissions;
    private final List<Registered> commands = new ArrayList<>();
    private long next;
    private Loan active;

    public CalciteV1Commands(CalciteV1PermissionService permissions) {
        this.permissions = Objects.requireNonNull(permissions);
    }

    public enum Sender { PLAYER, CONSOLE, RCON }
    public record Source(Sender sender, long player) {
        public Source {
            Objects.requireNonNull(sender);
            if (sender == Sender.PLAYER && !new CalciteV1.Handle(player).isKind(1)
                    || sender != Sender.PLAYER && player != 0) throw new IllegalArgumentException("invalid sender");
        }
        public static Source player(long handle) { return new Source(Sender.PLAYER, handle); }
        public static Source console() { return new Source(Sender.CONSOLE, 0); }
        public static Source rcon() { return new Source(Sender.RCON, 0); }
    }
    public record Reply(byte[] text, boolean failure) {
        public Reply { text = text.clone(); }
        @Override public byte[] text() { return text.clone(); }
    }
    public record Resolved(String plugin, long handle, boolean global, byte[] input) {
        public Resolved { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }
    record Registration(int status, long handle) {}
    private record Argument(String name,String parser,double min,double max,long minLong,long maxLong,byte[] wire,boolean askServer) {}
    private record Spec(List<String> path,ListTag pathTag,List<Argument> args,int optional,String permission,boolean global) {}
    private record Registered(String plugin, long handle, Spec spec) {}
    private static final Map<String, Integer> PARSERS = Map.of(
            "bool", 4, "double", 11, "float", 15, "greedy_string", 20, "integer", 24,
            "long", 29, "quoted_string", 42, "word", 62);

    private void owner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("command service owner mismatch");
    }
    private void idle() {
        owner();
        if (active != null) throw new IllegalStateException("command service already lent");
    }

    public Loan begin(CalciteV1.Invocation invocation, String plugin) {
        idle();
        if (plugin == null || !word(plugin) || plugin.contains(".") || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin ID");
        active = new Loan(Objects.requireNonNull(invocation), plugin);
        return active;
    }

    /** Drop registrations on endpoint retirement. */
    public void forgetPlugin(String plugin) {
        idle();
        commands.removeIf(c -> c.plugin().equals(plugin));
    }

    public final class Loan implements AutoCloseable {
        private final CalciteV1.Invocation invocation;
        private final String plugin;
        private final List<Registered> staged = new ArrayList<>();
        private final List<Reply> replies = new ArrayList<>();
        private int bytes;
        private Loan(CalciteV1.Invocation invocation, String plugin) {
            this.invocation = invocation; this.plugin = plugin;
        }
        private void live() {
            owner();
            if (active != this) throw new IllegalStateException("command loan expired");
        }
        Registration register(byte[] bytes) {
            live();
            var token = invocation.token();
            if (!token.inLoad() || token.scope() != CalciteV1.Scope.GLOBAL.code()) return new Registration(CalciteV1.WRONG_PHASE, 0);
            final Spec spec;
            try { spec = readSpec(bytes); }
            catch (IOException | IllegalArgumentException e) { return new Registration(BAD_LAYOUT, 0); }
            for (var old : combined()) {
                if (!old.plugin().equals(plugin)) continue;
                if (conflicts(old.spec(), spec)) return new Registration(CONFLICT, 0);
            }
            if (commands.size() + staged.size() >= MAX_COMMANDS || next + staged.size() > 0xffff_fffeL)
                return new Registration(BUDGET, 0);
            long handle = CalciteV1.Handle.make(16, next + staged.size(), 1).raw();
            staged.add(new Registered(plugin, handle, spec));
            return new Registration(0, handle);
        }
        private List<Registered> combined() {
            var all = new ArrayList<>(commands);
            all.addAll(staged);
            return all;
        }
        int reply(byte[] text, boolean failure) {
            live();
            if (text.length > MAX_REPLY) return BAD_ARGUMENT;
            try {
                Tag tag = NbtCodec.readNetwork(text);
                if (!component(tag, 0) || failure && !depthFits(tag, 62)) return BAD_ARGUMENT;
            } catch (IOException | IllegalArgumentException e) { return BAD_ARGUMENT; }
            if (text.length > MAX_EFFECTS - bytes) return BUDGET;
            bytes += text.length;
            replies.add(new Reply(text, failure));
            return 0;
        }
        /** Publish after the guest returns successfully. Replies are returned in insertion order. */
        public List<Reply> finish(boolean success) {
            live();
            if (success) {
                commands.addAll(staged);
                next += staged.size();
            }
            var result = success ? List.copyOf(replies) : List.<Reply>of();
            active = null;
            return result;
        }
        @Override public void close() { owner(); if (active == this) finish(false); }
    }

    private static boolean word(String s) { return s != null && s.matches("[a-z0-9_.-]{1,64}"); }
    private static Spec readSpec(byte[] bytes) throws IOException {
        if (bytes.length > MAX_SPEC || !(NbtCodec.readNetwork(bytes) instanceof CompoundTag root)) throw new IllegalArgumentException();
        var fields = root.children();
        if (!(fields.get("path") instanceof ListTag path) || path.elements().isEmpty() || path.elements().size() > 8)
            throw new IllegalArgumentException();
        var words = new ArrayList<String>();
        for (Tag t : path.elements()) {
            if (!(t instanceof StringTag s)) throw new IllegalArgumentException();
            String w=s.value();
            // CAL-1635: the first literal may include one slash of its own; it is part of
            // the registered name, not a player's leading chat slash. Later words and
            // argument names retain the original grammar.
            if (!word(words.isEmpty()&&w.startsWith("/")?w.substring(1):w)) throw new IllegalArgumentException();
            words.add(w);
        }
        var args = new ArrayList<Argument>();
        var names = new HashSet<String>();
        Tag rawArgs = fields.get("args");
        if (rawArgs != null && !(rawArgs instanceof ListTag)) throw new IllegalArgumentException();
        if (rawArgs instanceof ListTag list) for (Tag t : list.elements()) {
            if (!(t instanceof CompoundTag c) || !(c.children().get("name") instanceof StringTag name)
                    || !word(name.value()) || !names.add(name.value())
                    || !(c.children().get("parser") instanceof StringTag parser) || !PARSERS.containsKey(parser.value()))
                throw new IllegalArgumentException();
            Tag suggestion=c.children().get("suggest");
            if(suggestion!=null&&!(suggestion instanceof StringTag))throw new IllegalArgumentException();
            boolean askServer=suggestion instanceof StringTag named&&named.value().equals("ask_server");
            Tag props = c.children().get("props");
            if (props != null && !(props instanceof CompoundTag)) throw new IllegalArgumentException();
            args.add(argument(name.value(),parser.value(),props instanceof CompoundTag p?p.children():Map.of(),askServer));
        }
        if (args.size() > 16) throw new IllegalArgumentException();
        for (int i = 0; i + 1 < args.size(); i++)
            if (args.get(i).parser().equals("greedy_string")) throw new IllegalArgumentException();
        int optional = args.size();
        if (fields.get("optional_from") instanceof IntTag n) {
            if (n.value() >= 0 && n.value() <= args.size()) optional = n.value();
        } else if (fields.containsKey("optional_from")) throw new IllegalArgumentException();
        String scope = fields.get("scope") instanceof StringTag s ? s.value() : "region";
        if (fields.containsKey("scope") && !(fields.get("scope") instanceof StringTag)
                || !scope.equals("region") && !scope.equals("global")) throw new IllegalArgumentException();
        String permission = fields.get("permission") instanceof StringTag s ? s.value() : "";
        if (fields.containsKey("permission") && !(fields.get("permission") instanceof StringTag)
                || !permission.isEmpty() && !PluginPermissions.validNode(permission)) throw new IllegalArgumentException();
        return new Spec(List.copyOf(words),new ListTag(8,words.stream().map(w->(Tag)new StringTag(w)).toList()),
                List.copyOf(args),optional,permission,scope.equals("global"));
    }

    private static Argument argument(String name,String parser,Map<String,Tag> props,boolean askServer)throws IOException {
        boolean numeric = Set.of("integer", "long", "float", "double").contains(parser);
        double min = -Double.MAX_VALUE, max = Double.MAX_VALUE;
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            if (numeric) {
                int flags = (props.containsKey("min") ? 1 : 0) | (props.containsKey("max") ? 2 : 0);
                out.writeByte(flags);
                if ((flags & 1) != 0) min = bound(parser, props.get("min"), out);
                if ((flags & 2) != 0) max = bound(parser, props.get("max"), out);
                if (min > max) throw new IllegalArgumentException();
            }
        }
        byte[] wire = bytes.toByteArray();
        long minLong = Long.MIN_VALUE, maxLong = Long.MAX_VALUE;
        if (parser.equals("long")) {
            var bounds = java.nio.ByteBuffer.wrap(wire);
            int flags = bounds.get() & 255;
            if ((flags & 1) != 0) minLong = bounds.getLong();
            if ((flags & 2) != 0) maxLong = bounds.getLong();
            if (minLong > maxLong) throw new IllegalArgumentException();
        }
        return new Argument(name,parser,min,max,minLong,maxLong,wire,askServer);
    }
    private static double bound(String parser, Tag tag, DataOutputStream out) throws IOException {
        if (parser.equals("integer") || parser.equals("long")) {
            long value = switch (tag) {
                case ByteTag v -> v.value(); case ShortTag v -> v.value();
                case IntTag v -> v.value(); case LongTag v -> v.value();
                default -> throw new IllegalArgumentException();
            };
            if (parser.equals("long")) out.writeLong(value);
            else {
                if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) throw new IllegalArgumentException();
                out.writeInt((int)value);
            }
            return value;
        }
        double n = switch (tag) {
            case ByteTag v -> v.value(); case ShortTag v -> v.value(); case IntTag v -> v.value();
            case LongTag v -> v.value(); case FloatTag v -> v.value(); case DoubleTag v -> v.value();
            default -> throw new IllegalArgumentException();
        };
        if (!Double.isFinite(n)) throw new IllegalArgumentException();
        switch (parser) {
            case "float" -> { if (!Float.isFinite((float)n)) throw new IllegalArgumentException(); out.writeFloat((float)n); }
            case "double" -> out.writeDouble(n);
            default -> throw new IllegalArgumentException();
        }
        return n;
    }

    private static boolean conflicts(Spec a, Spec b) {
        if (a.path().equals(b.path())) return true;
        return argumentLiteral(a, b) || argumentLiteral(b, a);
    }
    private static boolean argumentLiteral(Spec a, Spec b) {
        int n = a.path().size();
        return !a.args().isEmpty() && b.path().size() > n && a.path().equals(b.path().subList(0, n))
                && a.args().getFirst().name().equals(b.path().get(n));
    }

    private boolean allowed(Registered c, Source source) {
        return source.sender() == Sender.PLAYER ? permissions.allows(source.player(), c.spec().permission()) : c.spec().global();
    }

    private Map<String, String> bareOwners(Set<String> vanillaRoots) {
        var result = new HashMap<String, String>();
        for (var c : commands) {
            String root = c.spec().path().getFirst();
            if (!vanillaRoots.contains(root)) result.merge(root, c.plugin(), (a, b) -> a.compareTo(b) <= 0 ? a : b);
        }
        return result;
    }

    /** Add the sender's visible commands to an authoritative stock tree. Use the same stock root
     * names when resolving input. The caller decides when to resend the resulting packet. */
    public CommandTreePacket.Tree merge(CommandTreePacket.Tree stock, Source source) {
        return merge(stock, source, Set.of());
    }

    /** Hidden stock names stay reserved even when permission filtering removes their nodes. */
    public CommandTreePacket.Tree merge(CommandTreePacket.Tree stock, Source source, Set<String> reservedRoots) {
        idle();
        Objects.requireNonNull(stock); Objects.requireNonNull(source);
        var nodes = new ArrayList<>(stock.nodes());
        int root = stock.root();
        var stockRoots = new HashSet<>(reservedRoots);
        stockRoots.addAll(roots(stock));
        var owners = bareOwners(stockRoots);
        var ordered = new ArrayList<>(commands);
        ordered.sort(Comparator.comparing(Registered::plugin)); // stable within each plugin
        for (var c : ordered) {
            if (!allowed(c, source)) continue;
            var s = c.spec();
            String first = s.path().getFirst();
            var roots = new ArrayList<String>();
            if (c.plugin().equals(owners.get(first))) roots.add(first);
            roots.add(c.plugin() + ":" + first);
            for (String name : roots) {
                int at = child(nodes, root, new CommandTreePacket.Literal(name));
                for (int i = 1; i < s.path().size(); i++)
                    at = child(nodes, at, new CommandTreePacket.Literal(s.path().get(i)));
                if (s.optional() == 0) executable(nodes, at);
                for (int i = 0; i < s.args().size(); i++) {
                    var a = s.args().get(i);
                    at = child(nodes, at, new CommandTreePacket.Argument(a.name(), PARSERS.get(a.parser()),
                            a.wire(),a.askServer()?Optional.of(new CommandTreePacket.Suggestion(0,List.of())):Optional.empty()));
                    if (i + 1 >= s.optional()) executable(nodes, at);
                }
            }
        }
        return new CommandTreePacket.Tree(nodes, root);
    }

    /** Root names for the matching resolve call, captured before merging. */
    public static Set<String> roots(CommandTreePacket.Tree stock) {
        var roots = new HashSet<String>();
        for (int child : stock.nodes().get(stock.root()).children())
            if (stock.nodes().get(child).kind() instanceof CommandTreePacket.Literal l) roots.add(l.name());
        return Set.copyOf(roots);
    }

    private static int child(ArrayList<CommandTreePacket.Node> nodes, int parent, CommandTreePacket.Kind kind) {
        var p = nodes.get(parent);
        String name = kind instanceof CommandTreePacket.Literal l ? l.name() : ((CommandTreePacket.Argument)kind).name();
        for (int index : p.children()) {
            var old = nodes.get(index).kind();
            if (old instanceof CommandTreePacket.Literal l && kind instanceof CommandTreePacket.Literal && l.name().equals(name)
                    || old instanceof CommandTreePacket.Argument a && kind instanceof CommandTreePacket.Argument && a.name().equals(name))
                return index;
        }
        if (nodes.size() >= 65536) throw new IllegalStateException("command tree node budget exceeded");
        int index = nodes.size();
        nodes.add(new CommandTreePacket.Node(kind, false, false, List.of(), OptionalInt.empty()));
        var children = new ArrayList<>(p.children()); children.add(index);
        nodes.set(parent, new CommandTreePacket.Node(p.kind(), p.executable(), p.restricted(), children, p.redirect()));
        return index;
    }

    private static void executable(ArrayList<CommandTreePacket.Node> nodes, int index) {
        var n = nodes.get(index);
        nodes.set(index, new CommandTreePacket.Node(n.kind(), true, n.restricted(), n.children(), n.redirect()));
    }

    private static String writtenRoot(String line) {
        int space=line.indexOf(' ');
        return space<0?line:line.substring(0,space);
    }

    /**
     * Membership in the unprojected merged root, as native Merged.names. This is only a
     * name check (e.g. to validate a future preprocess edit), never a permission decision.
     */
    public boolean names(String line,Set<String> vanillaRoots) {
        idle();Objects.requireNonNull(vanillaRoots);
        if(line==null||line.isEmpty())return false;
        String root=writtenRoot(line);
        if(vanillaRoots.contains(root))return true;
        for(var command:commands){
            String first=command.spec().path().getFirst();
            if(root.equals(first)||root.equals(command.plugin()+":"+first))return true;
        }
        return false;
    }

    /** Resolve a complete command without the slash a player types. A slash actually
     * registered as part of the first literal is retained. Empty means unhandled or invalid. */
    public Optional<Resolved> resolve(String line, Source source, Set<String> vanillaRoots) {
        idle();
        Objects.requireNonNull(source);
        if (line == null || line.isEmpty() || line.length() > 4096) return Optional.empty();
        String writtenRoot=writtenRoot(line);
        var owners = bareOwners(Set.copyOf(vanillaRoots));
        Registered best = null;
        CompoundTag payload = null;
        for (var c : commands) {
            var spec = c.spec();
            String root = spec.path().getFirst();
            String first = c.plugin().equals(owners.get(root)) ? root : c.plugin() + ":" + root;
            // A plugin's namespaced root is always available, including when it owns the bare root.
            if (!writtenRoot.equals(first) && !writtenRoot.equals(c.plugin() + ":" + root)) continue;
            if (!allowed(c, source)) continue;
            CompoundTag candidate = parse(line, writtenRoot.length(), spec, source);
            if (candidate != null && (best == null || spec.path().size() > best.spec().path().size())) {
                best = c; payload = candidate;
            }
        }
        if (best == null) return Optional.empty();
        try {
            return Optional.of(new Resolved(best.plugin(), best.handle(), best.spec().global(), NbtCodec.writeNetwork(payload)));
        } catch (IOException e) { return Optional.empty(); }
    }

    private static int literalEnd(String line,int at,Spec spec) {
        for(int i=1;i<spec.path().size();i++){
            String literal=spec.path().get(i);
            if(at>=line.length()||line.charAt(at++)!=' '||!line.startsWith(literal,at))return -1;
            at+=literal.length();
            if(at<line.length()&&line.charAt(at)!=' ')return -1;
        }
        return at;
    }

    private static CompoundTag parse(String line,int at,Spec spec,Source source) {
        at=literalEnd(line,at,spec);if(at<0)return null;
        var values = new LinkedHashMap<String, Tag>();
        var raw = new LinkedHashMap<String, Tag>();
        for (int i = 0; i < spec.args().size(); i++) {
            if (at == line.length()) {
                if (i < spec.optional()) return null;
                break;
            }
            if (line.charAt(at++) != ' ' || at == line.length()) return null;
            var arg = spec.args().get(i);
            int start=at;
            var parsed=parseArgument(line,start,arg);
            if(parsed==null)return null;
            at=parsed.end();
            values.put(arg.name(),parsed.value());
            raw.put(arg.name(),new StringTag(line.substring(start,at)));
        }
        if (at != line.length()) return null;
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("command", new StringTag(spec.path().getFirst()));
        fields.put("path",spec.pathTag());
        fields.put("sender", new StringTag(source.sender().name().toLowerCase(Locale.ROOT)));
        if (source.sender() == Sender.PLAYER) fields.put("player", new LongTag(source.player()));
        fields.put("args", new CompoundTag(values));
        fields.put("raw", new CompoundTag(raw));
        return new CompoundTag(fields);
    }
    private record ParsedArgument(Tag value,int end) {}
    private static ParsedArgument parseArgument(String line,int start,Argument arg) {
        if(start>=line.length())return null;
        int at=start;
            String value;
            if (arg.parser().equals("greedy_string")) {
                value = line.substring(at); at = line.length();
            } else if (arg.parser().equals("quoted_string") && (line.charAt(at) == '"' || line.charAt(at) == '\'')) {
                char quote = line.charAt(at++);
                var buf = new StringBuilder();
                boolean closed = false;
                while (at < line.length()) {
                    char ch = line.charAt(at++);
                    if (ch == quote) { closed = true; break; }
                    if (ch == '\\') {
                        if (at == line.length()) return null;
                        ch = line.charAt(at++);
                        if (ch != quote && ch != '\\') return null;
                    }
                    buf.append(ch);
                }
                if (!closed) return null;
                value = buf.toString();
            } else {
                while (at < line.length() && line.charAt(at) != ' ') at++;
                value = line.substring(start, at);
            }
            if (at < line.length() && line.charAt(at) != ' ' || at == start) return null;
            Tag parsed = scalar(arg, value);
            if (parsed == null) return null;
            return new ParsedArgument(parsed,at);
    }

    /** A permission-checked callback and the absolute UTF-16 cursor where its argument begins. */
    public record SuggestionCall(Resolved command,int start) {}

    /** Resolve only an unambiguous scalar plugin argument on the same projected root as execution. */
    public Optional<SuggestionCall> suggest(String input,Source source,Set<String> vanillaRoots){
        idle();Objects.requireNonNull(source);
        if(input==null||input.isEmpty()||input.length()>32500||source.sender()!=Sender.PLAYER)return Optional.empty();
        int offset=input.startsWith("/")?1:0;
        String line=input.substring(offset),root=writtenRoot(line);
        if(root.isEmpty())return Optional.empty();
        var owners=bareOwners(Set.copyOf(vanillaRoots));
        Registered selected=null;int end=-1,depth=-1;boolean ambiguous=false;
        for(var c:commands){
            var spec=c.spec();String first=spec.path().getFirst();
            if(!root.equals(c.plugin()+":"+first)&&!(root.equals(first)&&c.plugin().equals(owners.get(first))))continue;
            if(!allowed(c,source))continue;
            int at=literalEnd(line,root.length(),spec);
            if(at<0)continue;
            int n=spec.path().size();
            if(n>depth){selected=c;end=at;depth=n;ambiguous=false;}
            else if(n==depth)ambiguous=true;
        }
        if(selected==null||ambiguous)return Optional.empty();
        var spec=selected.spec();
        int at=end;
        for(var arg:spec.args()){
            if(at>=line.length()||line.charAt(at++)!=' ')return Optional.empty();
            var prior=parseArgument(line,at,arg);
            // An argument that consumed the final input is still the current completion target.
            // Only a valid scalar followed by a separator can lead to the next argument.
            if(prior!=null&&prior.end()<line.length()){
                at=prior.end();continue;
            }
            if(!arg.askServer())return Optional.empty();
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("command",new StringTag(spec.path().getFirst()));
            fields.put("path",spec.pathTag());
            fields.put("sender",new StringTag("player"));
            fields.put("player",new LongTag(source.player()));
            fields.put("args",new CompoundTag(Map.of()));
            fields.put("suggest",new CompoundTag(Map.of("arg",new StringTag(arg.name()),"partial",new StringTag(line.substring(at)))));
            try{
                byte[] payload=NbtCodec.writeNetwork(new CompoundTag(fields));
                if(payload.length>65_536)return Optional.empty();
                return Optional.of(new SuggestionCall(new Resolved(selected.plugin(),selected.handle(),spec.global(),payload),offset+at));
            }catch(IOException malformed){return Optional.empty();}
        }
        return Optional.empty();
    }

    /** Native read_suggestions + SuggestionsBuilder.create: bounded list or optional UTF-16 skip,
     * exact duplicate/input removal and case-insensitive sorting with native hash bucket tie order. */
    public static calcite.wire.PlayCommandSuggestions.Response suggestionResponse(
            calcite.wire.PlayCommandSuggestions.Request request,int start,byte[] output){
        int end=request.command().length();
        if(start<0||start>end||output.length>1_048_576)return emptySuggestions(request);
        try{
            Tag answer=NbtCodec.readNetwork(output);
            int skip=0;
            if(answer instanceof CompoundTag compound){
                if(compound.children().get("from") instanceof IntTag n)skip=Math.max(0,n.value());
                answer=compound.children().get("options");
            }
            if(!(answer instanceof ListTag list))return emptySuggestions(request);
            start+=(int)Math.min((long)skip,end-start);
            String remaining=request.command().substring(start);
            var texts=new LinkedHashSet<String>();
            int taken=0;
            for(var value:list.elements())if(value instanceof StringTag text){
                if(taken++==256)break;
                String option=text.value();
                if(option.length()<=32767&&!option.equals(remaining))texts.add(option);
            }
            if(texts.isEmpty())return emptySuggestions(request);
            int cap=16;while(texts.size()*4>cap*3)cap*=2;
            final int mask=cap-1,range=(31+start)*31+end;
            var sorted=new ArrayList<>(texts);
            sorted.sort(Comparator.comparing((String text)->text.toLowerCase(Locale.ROOT)).thenComparingInt(text->{
                int h=((31+range)*31+text.hashCode())*31;
                return (h^(h>>>16))&mask;
            }));
            return new calcite.wire.PlayCommandSuggestions.Response(request.id(),start,end-start,sorted);
        }catch(IOException|IllegalArgumentException malformed){return emptySuggestions(request);}
    }

    private static calcite.wire.PlayCommandSuggestions.Response emptySuggestions(calcite.wire.PlayCommandSuggestions.Request request){
        return new calcite.wire.PlayCommandSuggestions.Response(request.id(),0,0,List.of());
    }

    private static Tag scalar(Argument arg, String s) {
        try {
            return switch (arg.parser()) {
                case "word", "quoted_string" -> s.matches("[0-9A-Za-z_+.\\-]*") || arg.parser().equals("quoted_string") && !s.isEmpty()
                        ? new StringTag(s) : null;
                case "greedy_string" -> new StringTag(s);
                case "bool" -> s.equals("true") ? new ByteTag((byte)1) : s.equals("false") ? new ByteTag((byte)0) : null;
                case "integer" -> { if (!s.matches("-?[0-9]+")) yield null; int n = Integer.parseInt(s); yield n >= arg.min() && n <= arg.max() ? new IntTag(n) : null; }
                case "long" -> { if (!s.matches("-?[0-9]+")) yield null; long n = Long.parseLong(s); yield n >= arg.minLong() && n <= arg.maxLong() ? new LongTag(n) : null; }
                case "float" -> { if (!s.matches("-?[0-9.]+")) yield null; float n = Float.parseFloat(s); yield Float.isFinite(n) && n >= arg.min() && n <= arg.max() ? new FloatTag(n) : null; }
                case "double" -> { if (!s.matches("-?[0-9.]+")) yield null; double n = Double.parseDouble(s); yield Double.isFinite(n) && n >= arg.min() && n <= arg.max() ? new DoubleTag(n) : null; }
                default -> null;
            };
        } catch (NumberFormatException e) { return null; }
    }

    private static boolean component(Tag t, int depth) {
        if (depth > 60) return false;
        if (t instanceof StringTag) return true;
        if (t instanceof ListTag list) return !list.elements().isEmpty() && list.elements().stream().allMatch(v -> component(v, depth + 1));
        if (!(t instanceof CompoundTag c)) return false;
        var m = c.children();
        boolean content = m.get("text") instanceof StringTag || m.get("translate") instanceof StringTag
                || m.get("keybind") instanceof StringTag || m.get("selector") instanceof StringTag
                || m.get("score") instanceof CompoundTag || m.get("nbt") instanceof StringTag;
        if (!content) return false;
        if (m.get("extra") instanceof ListTag extra && !extra.elements().stream().allMatch(v -> component(v, depth + 1))) return false;
        return !m.containsKey("extra") || m.get("extra") instanceof ListTag;
    }
    private static boolean depthFits(Tag t, int depth) {
        if (depth < 0) return false;
        if (t instanceof CompoundTag c) return c.children().values().stream().allMatch(v -> depthFits(v, depth - 1));
        if (t instanceof ListTag l) return l.elements().stream().allMatch(v -> depthFits(v, depth - 1));
        return true;
    }
}
