package calcite.world;

// MIT Calcite server/updater.calx and server/config.calx, CAL-3272 (#1846).
// A local read-only native channel selection. No downloader or installer.
import calcite.config.OrderedProperties;
import calcite.data.JsonReader;
import calcite.data.ProgressJson;
import calcite.wire.MinecraftProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class ReleasePlan {
    private ReleasePlan(){}
    static final int MAX_META_BYTES=2*1024*1024;
    private static final Pattern MC_VERSION=Pattern.compile("[0-9]+(?:\\.[0-9]+){1,2}");
    private static final Pattern CANONICAL_U16=Pattern.compile("(?:0|[1-9][0-9]{0,4})");
    enum Channel { RELEASE,NIGHTLY }
    enum Status { NO_BUILD,CURRENT,RELEASE_LATER,AVAILABLE }

    record Build(String tag,String pluginApi,Integer protocol,String wasmtime,String commit,String built,long changes){}
    record Line(String version,String kind,Build build,List<Build> builds){}
    record Release(Line line,String base){}
    record Manifest(String latestVersion,List<Line> lines,List<Release> releases){
        List<Line> inChannel(Channel channel){
            if(channel==Channel.NIGHTLY)return lines;
            // Native keeps the first occurrence position of each Minecraft
            // version, replacing the line in that position only by newer semver.
            var newest=new LinkedHashMap<String,Line>();
            for(var entry:releases){
                var line=entry.line();var prior=newest.get(line.version());
                if(prior==null||compareTags(line.build().tag(),prior.build().tag())>0)
                    newest.put(line.version(),line);
            }
            return List.copyOf(newest.values());
        }
        Optional<Release> release(String name){
            return releases.stream().filter(r->r.line().build().tag().equals(name)).findFirst();
        }
    }
    record Plan(Channel channel,String setting,Status status,Line update,List<Line> upgrades,List<Line> candidates){}

    static String setting(OrderedProperties p) {
        String value=p.get("update-channel");
        return "release".equals(value)||"nightly".equals(value)?value:"auto";
    }
    static Channel channel(String setting,String tag) {
        if(setting.equals("release"))return Channel.RELEASE;
        if(setting.equals("nightly")||!WorldBuildRecord.release(tag))return Channel.NIGHTLY;
        return Channel.RELEASE;
    }
    static int compareVersions(String a,String b) {
        var x=a.split("\\.",-1);var y=b.split("\\.",-1);
        for(int i=0;i<Math.max(x.length,y.length);i++){
            long l=i<x.length?component(x[i]):0,r=i<y.length?component(y[i]):0;
            if(l!=r)return Long.compare(l,r);
        }
        return 0;
    }
    private static long component(String s){try{return Long.parseLong(s);}catch(NumberFormatException invalid){return 0;}}
    private static int compareTags(String a,String b){return compareVersions(a.substring(1),b.substring(1));}
    private static String text(Map<?,?> obj,String key){return obj.get(key) instanceof String s?s:"";}
    private static Long integer(Map<?,?> obj,String key){
        if(obj.get(key) instanceof JsonReader.NumberToken n)try{return Long.valueOf(n.text());}catch(NumberFormatException invalid){}
        return null;
    }
    private static long changes(Map<?,?> obj){Long n=integer(obj,"changes");return n==null?0:n;}
    private static Integer protocol(Map<?,?> obj){
        Long n=integer(obj,"protocol");return n!=null&&n>=1&&n<=Integer.MAX_VALUE?n.intValue():null;
    }
    private static int u16(String s){
        if(!CANONICAL_U16.matcher(s).matches())return -1;
        int n=Integer.parseInt(s);return n<=65535?n:-1;
    }
    private static String versionMetadata(Map<?,?> obj,String key,boolean api){
        String value=text(obj,key);
        if(value.length()>(api?13:17))return null;
        var parts=value.split("\\.",-1);
        if(parts.length!=3||u16(parts[0])<=0||u16(parts[1])<0||u16(parts[2])<0||api&&!parts[2].equals("0"))return null;
        return value;
    }
    private static Build build(Map<?,?> obj,String tag){
        return new Build(tag,versionMetadata(obj,"plugin_api",true),protocol(obj),
                versionMetadata(obj,"wasmtime_version",false),text(obj,"commit"),text(obj,"built"),changes(obj));
    }
    static Optional<Manifest> parse(String input){
        // JsonReader's tree format matches the ordinary native JSON owner,
        // but a bounded local diagnostic must reject pathological recursion.
        if(!boundedNesting(input))return Optional.empty();
        final Object parsed;
        try{parsed=JsonReader.parseTree(input);}
        catch(IllegalArgumentException invalid){return Optional.empty();}
        if(!(parsed instanceof Map<?,?> obj)||!(obj.get("lines") instanceof List<?> rawLines))return Optional.empty();
        var lines=new ArrayList<Line>();var releases=new ArrayList<Release>();
        for(Object row:rawLines){
            if(!(row instanceof Map<?,?> lo))continue;
            String version=text(lo,"version"),tag=text(lo,"tag");
            if(version.isEmpty()||!WorldBuildRecord.tag(tag)||WorldBuildRecord.release(tag))continue;
            Build advertised=build(lo,tag);var builds=new ArrayList<Build>();
            String api=null,wasmtime=null;Integer proto=null;
            if(lo.get("builds") instanceof List<?> raws)for(Object item:raws){
                if(!(item instanceof Map<?,?> bo))continue;
                String bt=text(bo,"tag");
                if(!WorldBuildRecord.tag(bt))continue;
                Build b=build(bo,bt);
                if(bt.equals(tag)){
                    if(Objects.equals(b.pluginApi(),advertised.pluginApi()))api=b.pluginApi();
                    if(Objects.equals(b.protocol(),advertised.protocol()))proto=b.protocol();
                    if(Objects.equals(b.wasmtime(),advertised.wasmtime()))wasmtime=b.wasmtime();
                }
                builds.add(b);
            }
            Build selected=new Build(tag,api,proto,wasmtime,advertised.commit(),advertised.built(),advertised.changes());
            lines.add(new Line(version,text(lo,"kind"),selected,List.copyOf(builds)));
        }
        if(obj.get("releases") instanceof List<?> rawReleases)for(Object row:rawReleases){
            if(!(row instanceof Map<?,?> r))continue;
            String tag=text(r,"tag"),mc=text(r,"minecraft");
            if(!WorldBuildRecord.release(tag)||!MC_VERSION.matcher(mc).matches())continue;
            releases.add(new Release(new Line(mc,"release",build(r,tag),List.of()),text(r,"base")));
        }
        return Optional.of(new Manifest(text(obj,"latest_version"),List.copyOf(lines),List.copyOf(releases)));
    }

    private static boolean boundedNesting(String text){
        int depth=0;boolean quoted=false,escaped=false;
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(quoted){
                if(escaped)escaped=false;
                else if(c=='\\')escaped=true;
                else if(c=='"')quoted=false;
            }else if(c=='"')quoted=true;
            else if(c=='{'||c=='['){if(++depth>64)return false;}
            else if(c=='}'||c==']'){if(--depth<0)return false;}
        }
        return depth==0&&!quoted;
    }

    static boolean newer(Line line,WorldBuildRecord.Identity current){
        if(current.commit().isEmpty())return true;
        String tag=line.build().tag();
        if(!current.tag().isEmpty()&&current.tag().equals(tag))return false;
        if(WorldBuildRecord.release(tag))return !WorldBuildRecord.release(current.tag())||compareTags(tag,current.tag())>0;
        return line.build().commit().isEmpty()||!line.build().commit().equals(current.commit());
    }
    static boolean goesBack(Manifest manifest,Line line,WorldBuildRecord.Identity current){
        String tag=line.build().tag();
        if(current.commit().isEmpty()||!WorldBuildRecord.release(tag))return false;
        String base=manifest.release(tag).map(Release::base).orElse("");
        return WorldBuildRecord.ahead(current.tag(),current.base(),tag,base);
    }
    static Plan plan(Manifest manifest,String setting,String version,WorldBuildRecord.Identity current){
        Channel selected=channel(setting,current.tag());
        var candidates=manifest.inChannel(selected);
        Line same=candidates.stream().filter(l->l.version().equals(version)).findFirst().orElse(null);
        Status status=same==null?Status.NO_BUILD:!newer(same,current)?Status.CURRENT:
                goesBack(manifest,same,current)?Status.RELEASE_LATER:Status.AVAILABLE;
        var upgrades=candidates.stream().filter(l->compareVersions(l.version(),version)>0).toList();
        return new Plan(selected,setting,status,same,upgrades,candidates);
    }

    private static byte[] local(Path path)throws IOException {
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>MAX_META_BYTES)
            throw new IOException("expected a bounded regular local file: "+path);
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            byte[] bytes=in.readNBytes(MAX_META_BYTES+1);
            if(bytes.length>MAX_META_BYTES)throw new IOException("local file exceeds 2 MiB: "+path);
            return bytes;
        }
    }
    private static Map<String,Object> row(Line row){
        var b=row.build();var out=new LinkedHashMap<String,Object>();
        out.put("version",row.version());out.put("kind",row.kind());out.put("tag",b.tag());
        out.put("commit",b.commit());out.put("built",b.built());out.put("changes",new JsonReader.NumberToken(Long.toString(b.changes())));
        out.put("plugin_api",b.pluginApi());
        out.put("protocol",b.protocol()==null?null:new JsonReader.NumberToken(b.protocol().toString()));
        out.put("wasmtime_version",b.wasmtime());
        return out;
    }

    /** Actual ServerMain local diagnostic entry; no download or state mutation. */
    public static int run(String[] args){
        var options=new HashMap<String,String>();
        if(args.length>=2&&args.length%2==0)for(int i=2;i<args.length;i+=2){
            if(!Set.of("--settings","--artifact","--sha256sums").contains(args[i])||options.putIfAbsent(args[i],args[i+1])!=null){options.clear();break;}
        }
        if(args.length<2||args.length%2!=0||options.size()!=(args.length-2)/2||options.containsKey("--artifact")!=options.containsKey("--sha256sums")){
            System.err.println("Usage: --release-plan LOCAL_MANIFEST [--settings LOCAL_CALCITE_PROPERTIES] [--artifact LOCAL_JAR --sha256sums LOCAL_SHA256SUMS]");return 2;
        }
        try{
            Path manifestPath=Path.of(args[1]),settingsPath=Path.of(options.getOrDefault("--settings","calcite.properties"));
            var properties=!options.containsKey("--settings")&&Files.notExists(settingsPath,NOFOLLOW_LINKS)
                    ?new OrderedProperties():OrderedProperties.decode(local(settingsPath)).properties();
            String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(local(manifestPath))).toString();
            var manifest=parse(text).orElseThrow(()->new IOException("invalid local release manifest"));
            var running=WorldBuildRecord.runningIdentity();
            var current=running.orElseGet(()->new WorldBuildRecord.Identity("","",""));
            var plan=plan(manifest,setting(properties),MinecraftProtocol.VERSION_NAME,current);
            var out=new LinkedHashMap<String,Object>();
            out.put("read_only",true);out.put("installation_supported",false);out.put("manifest_kind","native_release_metadata");out.put("stamped",running.isPresent());out.put("minecraft",MinecraftProtocol.VERSION_NAME);
            out.put("current_tag",current.tag());out.put("current_base",current.base());out.put("current_commit",current.commit());
            out.put("setting",plan.setting());out.put("channel",plan.channel().name().toLowerCase(Locale.ROOT));
            out.put("status",plan.status().name().toLowerCase(Locale.ROOT));
            out.put("latest_version",manifest.latestVersion());
            out.put("candidate",plan.update()==null?null:row(plan.update()));
            out.put("upgrades",plan.upgrades().stream().map(ReleasePlan::row).toList());
            out.put("channel_builds",plan.candidates().stream().map(ReleasePlan::row).toList());
            if(options.containsKey("--artifact")){
                String sums=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(local(Path.of(options.get("--sha256sums"))))).toString();
                var checked=LocalReleaseArtifact.verify(Path.of(options.get("--artifact")),sums,plan);
                out.put("artifact",Map.of("filename",checked.filename(),"sha256",checked.sha256(),"bytes",new JsonReader.NumberToken(Long.toString(checked.bytes())),
                        "tag",checked.tag(),"commit",checked.commit(),"local_checksum_verified",true,"signature_verified",false,"installed",false));
            }
            System.out.println(ProgressJson.encode(out,false));return 0;
        }catch(IOException|IllegalArgumentException invalid){
            System.err.println("Local release plan refused: "+invalid.getMessage());return 1;
        }
    }
}
