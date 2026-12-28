package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Cold, physically owned managed Anvil INITIALIZE_LIGHT cut and exact
 * retained-body FULL completion. Native #1769 also transports these through
 * provider journals; this local Anvil route exposes no provider/guest grant. */
public final class ManagedRealmPartialChunks {
    private ManagedRealmPartialChunks(){}
    public record Result(ChunkPos center,int columns,long bytes,boolean finished){}
    private static String digest(byte[] b){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static String digest(Path path)throws IOException{
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>64L*1024*1024)
            throw new IOException("managed chunk file is not a bounded real file");
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            var md=MessageDigest.getInstance("SHA-256");byte[] buf=new byte[65536];long size=0;
            for(int n;(n=in.read(buf))!=-1;){if((size+=n)>64L*1024*1024)throw new IOException("managed chunk file grew");md.update(buf,0,n);}
            return HexFormat.of().formatHex(md.digest());
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void empty(Path folder)throws IOException{
        if(!Files.isDirectory(folder,NOFOLLOW_LINKS))throw new IOException("managed storage folder missing");
        try(var paths=Files.list(folder)){if(paths.findAny().isPresent())throw new IOException("managed partial stage needs empty owned storage");}
    }
    private static List<ChunkPos> neighborhood(ChunkPos center)throws IOException{
        int bound=30_000_000>>4;
        if(center.x()<-bound+2||center.x()>=bound-2||center.z()<-bound+2||center.z()>=bound-2)
            throw new IOException("managed center outside supported world bounds");
        var rows=new ArrayList<ChunkPos>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var pos=new ChunkPos(center.x()+dx,center.z()+dz);
            if(pos.regionX()!=center.regionX()||pos.regionZ()!=center.regionZ())
                throw new IOException("managed partial neighborhood must fit one Anvil region");
            rows.add(pos);
        }
        return List.copyOf(rows);
    }
    private static void emptySidecars(Path folder)throws IOException{
        empty(folder.resolve("entities"));empty(folder.resolve("poi"));
    }
    private static Path receiptRoot(Path root,boolean finish)throws IOException{
        Path dir=root.resolve(".calcite-java-managed-stages");
        if(finish){if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("managed stage receipt directory missing");return dir;}
        try{Files.createDirectory(dir);RescueFilesystem.syncDirectory(root);}
        catch(FileAlreadyExistsException e){if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("invalid stage receipt directory",e);}
        return dir;
    }
    private record Receipt(String descriptor,long time,ChunkPos center,String region,List<String> rows){
        byte[] bytes(){
            return ("calcite java managed stage v1\n"+descriptor+"\n"+time+"\n"+center.x()+" "+center.z()+"\n"+region+"\n"+
                    String.join("\n",rows)+"\n").getBytes(StandardCharsets.US_ASCII);
        }
    }
    private static Receipt read(Path file)throws IOException{
        if(!Files.isRegularFile(file,NOFOLLOW_LINKS)||Files.size(file)>2048)throw new IOException("missing or invalid managed stage receipt");
        byte[] bytes;
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){bytes=in.readNBytes(2049);}
        var words=new String(bytes,StandardCharsets.US_ASCII).split("\n",-1);
        if(words.length!=15||!words[0].equals("calcite java managed stage v1")||!words[14].isEmpty()||
                !words[1].matches("[0-9a-f]{64}")||!words[4].matches("[0-9a-f]{64}"))throw new IOException("invalid managed stage receipt");
        try{
            String[] coordinates=words[3].split(" ",-1);if(coordinates.length!=2)throw new IOException("invalid managed stage center");
            var rows=List.of(Arrays.copyOfRange(words,5,14));
            if(rows.stream().anyMatch(s->!s.matches("[0-9a-f]{64}")))throw new IOException("invalid managed stage rows");
            return new Receipt(words[1],Long.parseLong(words[2]),new ChunkPos(Integer.parseInt(coordinates[0]),Integer.parseInt(coordinates[1])),words[4],rows);
        }catch(NumberFormatException e){throw new IOException("invalid managed stage receipt",e);}
    }
    private static void force(Path file)throws IOException{
        try(var channel=java.nio.channels.FileChannel.open(file,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
    }
    static Result run(Path root,Path folder,String name,CompoundTag request,StockWorldGeneration generation,
            ChunkPos center,long gameTime,boolean finish)throws IOException{
        var positions=neighborhood(center);
        for(Path parent=folder.getParent();!parent.equals(root);parent=parent.getParent())
            if(Files.exists(parent.resolve("calcite-world.dat"),NOFOLLOW_LINKS))throw new IOException("nested managed world");
        if(Files.size(folder.resolve("calcite-world-managed"))!=0)throw new IOException("native managed marker is not empty");
        Path region=folder.resolve("region"),descriptor=folder.resolve("calcite-world.dat");
        String meta=digest(descriptor);
        String regionName="r."+center.regionX()+"."+center.regionZ()+".mca";
        Path target=region.resolve(regionName);
        emptySidecars(folder);
        Path receiptDir=receiptRoot(root,finish),receipt=receiptDir.resolve(digest(name.getBytes(StandardCharsets.US_ASCII))+".txt");
        if(finish){
            var saved=read(receipt);
            if(!saved.descriptor.equals(meta)||!saved.center.equals(center)||!saved.region.equals(digest(target)))
                throw new IOException("managed partial receipt stale or FULL already committed");
            // No unknown future neighbors or provider/sidecar writes.
            try(var files=Files.list(region)){if(!files.toList().equals(List.of(target)))throw new IOException("managed stage region set changed");}
            var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();long bytes=0;
            var bounds=new SavedChunkFeed.Dimension(generation.level().minY(),generation.level().height()/16,generation.sky());
            try(var file=AnvilRegionFile.openReadOnly(region,center.regionX(),center.regionZ())){
                if(!file.diagnostics().isEmpty())throw new IOException("invalid managed region header");
                int i=0;
                for(var pos:positions){
                    byte[] row=file.read(pos).orElseThrow(()->new IOException("missing managed partial column"));bytes+=row.length;
                    if(!digest(row).equals(saved.rows.get(i++)))throw new IOException("managed partial row changed");
                    var doc=ChunkNbtDocument.read(row);
                    if(!doc.position().equals(pos)||!doc.status().filter("minecraft:initialize_light"::equals).isPresent()
                            ||!new ByteTag((byte)0).equals(doc.tag().children().get("isLightOn")))
                        throw new IOException("unexpected managed partial column stage "+doc.status());
                    var terrain=TerrainHandoff.retainedForLighting(doc,bounds,true);
                    columns.put(pos,new FreshStockDecoration.Column(terrain,SavedChunkTicks.WORLDGEN.read(pos,doc.tag()),
                            (CompoundTag)doc.tag().children().get("structures")));
                }
            }
            var full=FreshStockLighting.finishStorage(center,columns,generation.sky(),SavedChunkTicks.WORLDGEN,saved.time,GeneratedBlockRegistry.stock());
            if(full.document().bytes().length>900000)throw new IOException("managed FULL requires external chunk storage");
            if(!full.entities().isEmpty()||!full.pois().isEmpty())throw new IOException("managed full sidecar unexpectedly required");
            ManagedAnvilRealm.verify(root,folder,request);emptySidecars(folder);
            if(!meta.equals(digest(descriptor))||!saved.region.equals(digest(target)))throw new IOException("managed stage changed before FULL publication");
            try(var file=AnvilRegionFile.openForReplay(region,center.regionX(),center.regionZ(),false)){
                full.document().writeTo(file,AnvilCompression.DEFLATE,1);file.force();
            }
            RescueFilesystem.syncDirectory(region);
            return new Result(center,9,bytes,true);
        }
        empty(region);
        if(Files.exists(receipt,NOFOLLOW_LINKS))throw new IOException("managed stage receipt already exists");
        var job=generation.begin(center);
        while(job.advance()){}
        var generated=job.take().orElseThrow(()->new IOException("generation did not produce managed neighborhood"));
        var rows=new ArrayList<String>();long bytes=0;
        Path stage=Files.createTempDirectory(receiptDir,".stage-");
        try{
            try(var file=AnvilRegionFile.open(stage,center.regionX(),center.regionZ(),true)){
                for(var pos:positions){
                    var doc=FreshStockLighting.parkManagedInitializeLight(Objects.requireNonNull(generated.get(pos)),gameTime);
                    byte[] row=doc.bytes();if(row.length>900000)throw new IOException("managed partial requires external chunk storage");rows.add(digest(row));bytes+=row.length;
                    doc.writeTo(file,AnvilCompression.DEFLATE,1);
                }
                file.force();
            }
            Path staged=stage.resolve(regionName);
            try(var files=Files.list(stage)){if(!files.toList().equals(List.of(staged)))throw new IOException("managed partial requires inline region records");}
            var captured=new Receipt(meta,gameTime,center,digest(staged),List.copyOf(rows));
            var mark=stage.resolve("receipt");Files.write(mark,captured.bytes(),StandardOpenOption.CREATE_NEW);force(mark);
            RescueFilesystem.syncDirectory(stage);
            ManagedAnvilRealm.verify(root,folder,request);empty(region);emptySidecars(folder);
            if(!meta.equals(digest(descriptor))||Files.exists(receipt,NOFOLLOW_LINKS))throw new IOException("managed source changed before partial publication");
            Files.move(staged,target,StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(region);
            // If interrupted before the durable receipt, the existing partial MCA is
            // retained but never trusted as this owner's completed stage.
            Files.move(mark,receipt,StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(receiptDir);
            return new Result(center,9,bytes,false);
        }finally{
            try(var files=Files.walk(stage)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
    public static int run(String[] args){
        if(args.length!=9){System.err.println("Usage: --stage-managed-chunk|--finish-managed-chunk WORLD OWNER:PATH TYPE GENERATOR SEED ASSETS X Z");return 2;}
        try{
            String name=args[2];int colon=name.indexOf(':');if(colon<=0)throw new IOException("managed name requires namespace");
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            try(var save=SavedWorldStart.open(Path.of(args[1]))){
                var result=save.managedChunk(name.substring(0,colon),name,request,new ChunkPos(Integer.parseInt(args[7]),Integer.parseInt(args[8])),
                        Path.of(args[6]),args[0].equals("--finish-managed-chunk"));
                System.out.println("Managed chunk "+result.center()+" "+(result.finished()?"FULL":"INITIALIZE_LIGHT x9")+" ("+result.bytes()+" retained bytes).");
            }
            return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Managed chunk refused: "+failure.getMessage());return 1;}
    }
}
