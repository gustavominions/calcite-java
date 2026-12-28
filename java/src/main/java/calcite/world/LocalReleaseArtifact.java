package calcite.world;

import calcite.wire.MinecraftProtocol;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.jar.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Native updater checksum parsing and bounded local Java artifact identity; never executes or extracts. */
final class LocalReleaseArtifact {
    private static final long MAX_ARCHIVE_BYTES=134_217_728L;
    private static final java.util.regex.Pattern HASH=java.util.regex.Pattern.compile("[0-9A-Fa-f]{64}");
    record Verified(String filename,String sha256,long bytes,String tag,String base,String commit){}
    static String expected(String text,String filename){
        for(var rows=text.lines().iterator();rows.hasNext();){
            String line=rows.next().strip();if(line.length()<66)continue;String hash=line.substring(0,64);
            if(!HASH.matcher(hash).matches())continue;String rest=line.substring(64).strip();if(rest.startsWith("*"))rest=rest.substring(1);
            if(rest.equals(filename))return hash.toLowerCase(Locale.ROOT);
        }return null;
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){return b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());}
    static Verified verify(Path artifact,String sums,ReleasePlan.Plan plan)throws IOException{
        if(plan.status()!=ReleasePlan.Status.AVAILABLE||plan.update()==null)throw new IOException("no forward local release candidate selected");
        var target=plan.update().build();if(!Objects.equals(target.protocol(),MinecraftProtocol.PROTOCOL_VERSION)
                ||!target.commit().matches("[0-9a-f]{40}|[0-9a-f]{64}"))throw new IOException("local candidate lacks exact stock protocol/commit identity");
        var path=artifact.toAbsolutePath().normalize();String name=path.getFileName().toString();if(!name.endsWith(".jar"))throw new IOException("expected a local Java release JAR");
        var before=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!before.isRegularFile()||before.size()<1||before.size()>MAX_ARCHIVE_BYTES)throw new IOException("local release archive exceeds 128 MiB or is not regular");
        String expected=expected(sums,name);if(expected==null)throw new IOException("local SHA256SUMS has no exact artifact entry");
        MessageDigest digest;try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        long count=0;try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            byte[] buffer=new byte[65536];for(int n;(n=in.read(buffer))>=0;){if(n==0)continue;count+=n;if(count>MAX_ARCHIVE_BYTES)throw new IOException("local release grew beyond 128 MiB");digest.update(buffer,0,n);}
        }
        String actual=HexFormat.of().formatHex(digest.digest());if(count!=before.size()||!actual.equals(expected)||!same(before,Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS)))throw new IOException("local release SHA-256 mismatch or changed artifact");
        var stampName=WorldBuildRecord.RESOURCE.substring(1);
        try(var jar=new JarFile(path.toFile(),false)){
            if(jar.size()>65535)throw new IOException("local release contains too many entries");
            int stamps=0,manifests=0,programs=0;
            for(var entries=jar.entries();entries.hasMoreElements();){String entry=entries.nextElement().getName();
                if(entry.equals(stampName))stamps++;else if(entry.equals("META-INF/MANIFEST.MF"))manifests++;else if(entry.equals("calcite/ServerMain.class"))programs++;}
            if(stamps!=1||manifests!=1||programs!=1)throw new IOException("ambiguous or missing Java release identity");
            var meta=jar.getJarEntry("META-INF/MANIFEST.MF");if(meta.getSize()<0||meta.getSize()>8192)throw new IOException("local release manifest exceeds bound");
            byte[] manifest;try(var in=jar.getInputStream(meta)){manifest=in.readNBytes(8193);}
            if(manifest.length>8192)throw new IOException("local release manifest exceeds bound");
            var attributes=new Manifest(new ByteArrayInputStream(manifest)).getMainAttributes();
            if(!"calcite.ServerMain".equals(attributes.getValue("Main-Class"))||attributes.getValue("Class-Path")!=null)
                throw new IOException("wrong local release entrypoint or external classpath");
            var stamp=jar.getJarEntry(stampName);if(stamp.getSize()<0||stamp.getSize()>256)throw new IOException("local release stamp exceeds bound");
            WorldBuildRecord.Identity identity;try(var in=jar.getInputStream(stamp)){identity=WorldBuildRecord.identity(in).orElseThrow(()->new IOException("invalid local release build stamp"));}
            if(!target.tag().equals(identity.tag())||!target.commit().equals(identity.commit()))throw new IOException("local Java release tag/commit does not match selected manifest");
            if(!same(before,Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS)))throw new IOException("local release changed while inspecting stamp");
            return new Verified(name,actual,count,identity.tag(),identity.base(),identity.commit());
        }
    }
}
