package calcite.world;

import calcite.ServerMain;
import calcite.wire.MinecraftProtocol;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** D3272: one explicitly pinned local same-program successor, never a downloader,
 * installer or arbitrary executable selector. A verified immutable private jar
 * is retained by the ordinary process holder until the final child has exited. */
public final class LocalReleaseHandoff implements AutoCloseable {
    public static final String OFFER_FILE="release-offer", MANIFEST_FILE="release-manifest";
    private static final long MAX_JAR=128L<<20;
    private final Path directory,jar;
    private final Offer offer;
    private LocalReleaseHandoff(Path directory,Path jar,Offer offer){this.directory=directory;this.jar=jar;this.offer=offer;}
    private static String utf8(byte[] bytes)throws IOException{return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();}
    private static boolean pin(String hash){return hash.matches("[0-9a-f]{64}");}
    private static WorldBuildRecord.Identity running()throws IOException{
        var current=WorldBuildRecord.runningIdentity().orElseThrow(()->new IOException("local successor requires a stamped running project JAR"));
        var a=WorldBuildRecord.class.getProtectionDomain().getCodeSource();var b=ServerMain.class.getProtectionDomain().getCodeSource();
        if(a==null||b==null||!a.getLocation().equals(b.getLocation()))throw new IOException("running project has a mixed code source");
        return current;
    }
    public record Offer(String manifest,String tag,String base,String commit,String sha256,String fromTag,String fromBase,String fromCommit){
        public Offer{Objects.requireNonNull(manifest);Objects.requireNonNull(tag);Objects.requireNonNull(base);Objects.requireNonNull(commit);Objects.requireNonNull(sha256);Objects.requireNonNull(fromTag);Objects.requireNonNull(fromBase);Objects.requireNonNull(fromCommit);}
        private ReleasePlan.Manifest parsed()throws IOException{return ReleasePlan.parse(manifest).orElseThrow(()->new IOException("invalid frozen local release manifest"));}
        private WorldBuildRecord.Identity current()throws IOException{
            var actual=running();if(!actual.tag().equals(fromTag)||!actual.base().equals(fromBase)||!actual.commit().equals(fromCommit))
                throw new IOException("the originating stamped project build changed");
            return actual;
        }
        private ReleasePlan.Plan plan(String setting)throws IOException{return ReleasePlan.plan(parsed(),setting,MinecraftProtocol.VERSION_NAME,current());}
        private boolean matches(ReleasePlan.Plan plan)throws IOException{
            var build=plan.update()==null?null:plan.update().build();if(plan.status()!=ReleasePlan.Status.AVAILABLE||build==null)return false;
            if(!tag.equals(build.tag())||!commit.equals(build.commit())||!Objects.equals(build.protocol(),MinecraftProtocol.PROTOCOL_VERSION))return false;
            if(WorldBuildRecord.release(tag)&&!parsed().release(tag).map(ReleasePlan.Release::base).orElse("").equals(base))return false;
            var current=current();return !WorldBuildRecord.ahead(current.tag(),current.base(),tag,base);
        }
        public boolean accepts(String setting)throws IOException{return matches(plan(setting));}
        public String check(String setting)throws IOException{
            var p=plan(setting);String selected=p.update()==null?"none":p.update().build().tag();
            return "Local update check: channel="+p.channel().name().toLowerCase(Locale.ROOT)+", status="+p.status().name().toLowerCase(Locale.ROOT)
                    +", selected="+selected+", pinned="+tag+", eligible="+matches(p)+". No download or installation.";
        }
    }
    public static LocalReleaseHandoff prepare(Path manifestPath,Path source,String hash)throws IOException{
        if(!pin(hash))throw new IOException("expected an independent lowercase SHA-256 pin");
        var current=running();String manifest=utf8(ReleasePlan.local(manifestPath));
        var parsed=ReleasePlan.parse(manifest).orElseThrow(()->new IOException("invalid local release manifest"));
        var name=source.getFileName().toString();
        if(!name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,119}\\.jar")||!Files.isRegularFile(source,NOFOLLOW_LINKS)
                ||Files.size(source)<1||Files.size(source)>MAX_JAR)throw new IOException("expected a bounded regular local project JAR");
        Path privateDir=Files.createTempDirectory("calcite-local-release-").toAbsolutePath().normalize(),frozen=privateDir.resolve(name);
        try{
            // Only the operator-pinned bytes can pass, even if the source is
            // replaced during the copy. The candidate never lives in the world.
            try(var in=Files.newInputStream(source,NOFOLLOW_LINKS);var out=FileChannel.open(frozen,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                byte[] buffer=new byte[65536];long copied=0;
                for(int got;(got=in.read(buffer))>=0;){if(got==0)continue;copied+=got;if(copied>MAX_JAR)throw new IOException("local candidate grew beyond 128 MiB");var b=ByteBuffer.wrap(buffer,0,got);while(b.hasRemaining())out.write(b);}
                out.force(true);
            }
            String sums=hash+"  "+name+"\n";IOException refused=null;
            for(String setting:List.of("release","nightly")){
                var selected=ReleasePlan.plan(parsed,setting,MinecraftProtocol.VERSION_NAME,current);
                if(selected.status()!=ReleasePlan.Status.AVAILABLE)continue;
                try{
                    var verified=LocalReleaseArtifact.verify(frozen,sums,selected);
                    var offer=new Offer(manifest,verified.tag(),verified.base(),verified.commit(),verified.sha256(),current.tag(),current.base(),current.commit());
                    if(offer.accepts(setting))return new LocalReleaseHandoff(privateDir,frozen,offer);
                }catch(IOException failure){refused=failure;}
            }
            throw new IOException("pinned local candidate is not a verified forward selected project release",refused);
        }catch(IOException|RuntimeException failure){
            try{Files.deleteIfExists(frozen);Files.deleteIfExists(privateDir);}catch(IOException cleanup){failure.addSuppressed(cleanup);}throw failure;
        }
    }
    public void writeOffer(Path control,String nonce)throws IOException{
        Files.writeString(control.resolve(MANIFEST_FILE),offer.manifest,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
        Files.writeString(control.resolve(OFFER_FILE),String.join("\n",nonce,offer.tag,offer.base,offer.commit,offer.sha256,offer.fromTag,offer.fromBase,offer.fromCommit),StandardCharsets.US_ASCII,
                StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
    }
    public static Optional<Offer> readOffer(Path control,String nonce)throws IOException{
        Path receipt=control.resolve(OFFER_FILE);
        if(Files.notExists(receipt,NOFOLLOW_LINKS))return Optional.empty();
        if(!Files.isRegularFile(receipt,NOFOLLOW_LINKS)||Files.size(receipt)>1024)throw new IOException("invalid holder release offer");
        String[] rows;try(var in=Files.newInputStream(receipt,NOFOLLOW_LINKS)){rows=new String(in.readNBytes(1025),StandardCharsets.US_ASCII).split("\n",-1);}
        if(rows.length!=8||!rows[0].equals(nonce)||!WorldBuildRecord.tag(rows[1])||!rows[3].matches("[0-9a-f]{40}|[0-9a-f]{64}")||!pin(rows[4])
                ||!WorldBuildRecord.tag(rows[5])||!rows[7].matches("[0-9a-f]{40}|[0-9a-f]{64}"))
            throw new IOException("invalid holder release offer identity");
        return Optional.of(new Offer(utf8(ReleasePlan.local(control.resolve(MANIFEST_FILE))),rows[1],rows[2],rows[3],rows[4],rows[5],rows[6],rows[7]));
    }
    /** After actual old child exit, recheck the isolated exact bytes and staged
     * identity. The parent never invokes a child-supplied path or installed binary. */
    public Path verifyForLaunch()throws IOException{
        for(String setting:List.of("release","nightly"))if(offer.accepts(setting)){
            var checked=LocalReleaseArtifact.verify(jar,offer.sha256+"  "+jar.getFileName()+"\n",offer.plan(setting));
            if(checked.tag().equals(offer.tag)&&checked.base().equals(offer.base)&&checked.commit().equals(offer.commit)&&checked.sha256().equals(offer.sha256))return jar;
        }
        throw new IOException("private pinned local successor changed");
    }
    @Override public void close()throws IOException{Files.deleteIfExists(jar);Files.deleteIfExists(directory);}
}
