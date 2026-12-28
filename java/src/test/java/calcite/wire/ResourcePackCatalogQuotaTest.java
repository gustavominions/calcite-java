package calcite.wire;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Native D2661 limits exercised through the same actual local HTTP/asset owner. */
public final class ResourcePackCatalogQuotaTest {
    private static final long CAP=262_144_000L,TOTAL=1_073_741_824L;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private interface Attempt{void run()throws Exception;}
    private static void refused(Attempt a,String text)throws Exception{
        try{a.run();throw new AssertionError("accepted over-limit publication");}
        catch(IOException expected){check(expected.getMessage().contains(text),expected.toString());}
    }
    private static String sha(Path file)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(file)));
    }
    private static String head(PreparedCohortListener server,ExecutorService worker,String hash)throws Exception{
        var future=worker.submit(()->{
            try(var c=server.accept()){
                var cfg=new LoginConfigurationSession.Configuration("fixture",List.of("minecraft:vanilla"),List.of(),List.of(),List.of());
                var session=new LoginConfigurationSession((n,d,a)->{throw new AssertionError("pack login");},cfg,new UUID(1747,1),-1,true);
                c.run(session,new LoginConfigurationSession.VerifiedSpawnPreparation(){protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(LoginConfigurationSession.VerifiedPreparation p){throw new AssertionError("pack preparation");}});
            }return null;
        });
        String reply;
        try(var s=new Socket()){s.connect(server.boundAddress());s.setSoTimeout(5000);s.getOutputStream().write(("HEAD /"+hash+".zip HTTP/1.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));s.getOutputStream().flush();reply=new String(s.getInputStream().readNBytes(4096),StandardCharsets.US_ASCII);}
        future.get(5,TimeUnit.SECONDS);return reply;
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("local-pack-quota");
        try(var worker=Executors.newSingleThreadExecutor()){
            var small=root.resolve("small.zip");ResourcePackSizeBoundaryTest.archive(small,0);long overhead=Files.size(small);
            var large=root.resolve("large.zip");ResourcePackSizeBoundaryTest.archive(large,CAP-overhead);
            var last=root.resolve("last.zip");ResourcePackSizeBoundaryTest.archive(last,TOTAL-4*CAP-overhead);
            var replacement=root.resolve("replacement.zip");ResourcePackSizeBoundaryTest.archive(replacement,1);
            check(Files.size(large)==CAP&&4*Files.size(large)+Files.size(last)==TOTAL,"sparse physical size boundary");
            var addr=new InetSocketAddress("127.0.0.1",0);
            try(var catalog=new ResourcePackDownloads("/");var listener=PreparedCohortListener.bind(addr,5000,5000,2)){
                listener.withPackDownloads(catalog);
                var upload=worker.submit(()->catalog.publishNamed("a",large,"first (copy)+.ZIP"));
                long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(catalog.waitingBytes()!=CAP&&!upload.isDone()&&System.nanoTime()<end)Thread.onSpinWait();
                check(catalog.waitingBytes()==CAP,"real detached inspection reservation not visible");
                refused(()->catalog.publishNamed("wait",small,"wait.zip"),"waiting to be inspected");
                String hash=upload.get(10,TimeUnit.SECONDS);check(catalog.waitingBytes()==0,"inspection reservation leaked");
                for(var name:List.of("b","c","d"))check(catalog.publishNamed(name,large,"other.zip").equals(hash),"same hash aliases");
                String endHash=catalog.publishNamed("last",last,"last.zip");
                refused(()->catalog.publishNamed("extra",small,"extra.zip"),"1073741824");
                check(head(listener,worker,hash).contains("filename=\"first (copy)+.zip\""),"native first sorted alias/download name");
                check(head(listener,worker,endHash).contains("Content-Length: "+Files.size(last)),"exact 1 GiB catalog accepted");
                check(catalog.withdrawNamed("a")&&head(listener,worker,hash).contains("filename=\"other.zip\""),"remaining identical hash lost");
                String newHash=catalog.publishNamed("d",replacement,"bad/\"☃name.zip");
                check(head(listener,worker,newHash).contains("filename=\"bad_name.zip\""),"native filename normalization");
                check(catalog.withdrawNamed("b")&&catalog.withdrawNamed("c")&&head(listener,worker,hash).startsWith("HTTP/1.1 404"),"retired last alias still served");
            }
            try(var catalog=new ResourcePackDownloads("/");var listener=PreparedCohortListener.bind(addr,5000,5000,2)){
                listener.withPackDownloads(catalog);
                String hash=sha(small);for(int i=0;i<128;i++)check(catalog.publishNamed(String.format(Locale.ROOT,"n%03d",i),small,"a.zip").equals(hash),"128 distinct native names");
                refused(()->catalog.publishNamed("overflow",small,"x.zip"),"128");
                String changed=catalog.publishNamed("n000",replacement,"replacement.zip");
                check(head(listener,worker,changed).startsWith("HTTP/1.1 200")&&head(listener,worker,hash).startsWith("HTTP/1.1 200"),"replace at count cap or alias retention");
                try(var separate=new ResourcePackDownloads("/")){check(separate.publishNamed("overflow",small,"x.zip").equals(hash),"independent local owner quota leaked");}
            }
            // The production fixed stock asset slot uses exactly the same atomic named catalog.
            try(var listener=PreparedCohortListener.bind(addr,5000,5000,2);var owner=LocalPluginPack.open(small,sha(small),listener.boundAddress())){
                owner.bind(listener);var old=owner.offer();String next=sha(replacement);
                check(head(listener,worker,old.hash()).contains("filename=\"plugin-assets.zip\""),"native asset filename");
                var change=owner.prepareReplacement(replacement,next);check(change.commit()&&owner.offer().hash().equals(next),"actual owner changed offer");
                check(head(listener,worker,old.hash()).startsWith("HTTP/1.1 404")&&head(listener,worker,next).startsWith("HTTP/1.1 200"),"actual atomic replacement catalog");
                check(owner.prepareRemoval().commit()&&owner.currentOffer().isEmpty()&&head(listener,worker,next).startsWith("HTTP/1.1 404"),"actual asset removal");
            }
            System.out.println("ok: actual local pack HTTP catalog 128 named slots, exact 1 GiB, aggregate pending 250 MiB, native same-hash aliases/filename, real pinned asset offer replace/remove");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
