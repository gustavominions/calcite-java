package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Native Network.prepare_anvil_world: new host-owned Anvil world is
 * published only as a complete sibling directory with descriptor, marker,
 * and three owned stores. No guest registration, template/provider, live
 * dimension transfer or arbitrary file source. */
public final class ManagedRealmCreation {
    private ManagedRealmCreation(){}
    public record Result(Path folder,boolean created,long seed){}
    enum Phase { STAGED, PUBLISHED }
    @FunctionalInterface interface Cut {void reached(Phase phase)throws IOException;}
    static void validateDescriptor(CompoundTag request)throws IOException{
        if(request==null||!request.children().keySet().equals(Set.of("dimension_type","generator","seed"))
                ||!(request.children().get("seed") instanceof LongTag)
                ||!(request.children().get("dimension_type") instanceof StringTag)
                ||!(request.children().get("generator") instanceof StringTag))
            throw new IOException("managed realm requires explicit type, generator and seed");
    }
    private static boolean absent(Path path)throws IOException{
        try{Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);return false;}
        catch(NoSuchFileException missing){return true;}
    }
    private static void realDirectory(Path path)throws IOException{
        if(!Files.isDirectory(path,NOFOLLOW_LINKS))throw new IOException("managed realm path is not a real directory: "+path.getFileName());
    }
    private static void notNested(Path parent)throws IOException{
        if(!absent(parent.resolve("calcite-world.dat"))||!absent(parent.resolve("calcite-world-managed"))||
                !absent(parent.resolve("storage")))throw new IOException("managed realm parent is another world or provider");
    }
    private static void force(Path file)throws IOException{
        try(var channel=FileChannel.open(file,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
    }
    static Result publish(Path root,String name,CompoundTag request,StockWorldGeneration generation,FileLock lease,Cut cut)throws IOException{
        if(!lease.isValid()||lease.isShared())throw new IOException("managed creation requires exclusive world lease");
        validateDescriptor(request);
        long seed=((LongTag)request.children().get("seed")).value();
        if(generation.seed()!=seed)throw new IOException("managed generator seed differs from descriptor");
        ManagedRealmRollback.requireNoPending(root,name);
        ManagedRealmSnapshot.absent(root.resolve(".calcite-world-ops"));
        Path folder=root.resolve("dimensions/"+name.replace(':','/'));
        var parents=new ArrayList<Path>();
        for(Path at=folder.getParent();!at.equals(root);at=at.getParent())parents.add(at);
        Collections.reverse(parents);
        // Validate every present component before creating any missing parent.
        for(var parent:parents)if(!absent(parent)){realDirectory(parent);notNested(parent);}
        if(!absent(folder)){
            realDirectory(folder);ManagedRealmSnapshot.preflight(root,folder,request);
            return new Result(folder,false,seed);
        }
        ManagedRealmRollback.noManagedJournal(root,name);
        for(var parent:parents){
            if(absent(parent)){Files.createDirectory(parent);RescueFilesystem.syncDirectory(parent.getParent());}
            realDirectory(parent);notNested(parent);
        }
        Path stage=folder.resolveSibling("~calcite-new-"+UUID.randomUUID());
        Files.createDirectory(stage);
        // Only the new private stage is written. Incomplete or complete stages
        // left by a failure are never mistaken for real world identifiers.
        for(String area:List.of("region","entities","poi")){
            var dir=Files.createDirectory(stage.resolve(area));RescueFilesystem.syncDirectory(dir);
        }
        Path marker=stage.resolve("calcite-world-managed"),descriptor=stage.resolve("calcite-world.dat");
        Files.createFile(marker);force(marker);
        try(var out=new GZIPOutputStream(Files.newOutputStream(descriptor,StandardOpenOption.CREATE_NEW,NOFOLLOW_LINKS))){
            out.write(NbtCodec.writeNamed(new Named("",request)));
        }
        force(descriptor);RescueFilesystem.syncDirectory(stage);
        ManagedRealmSnapshot.preflight(root,stage,request);
        RescueFilesystem.syncDirectory(stage.getParent());
        if(cut!=null)cut.reached(Phase.STAGED);
        if(!lease.isValid())throw new IOException("managed creation lease lost before publication");
        for(var parent:parents){realDirectory(parent);notNested(parent);}
        ManagedRealmRollback.requireNoPending(root,name);
        ManagedRealmRollback.noManagedJournal(root,name);
        ManagedRealmSnapshot.absent(folder);
        Files.move(stage,folder,StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(folder.getParent());
        if(cut!=null)cut.reached(Phase.PUBLISHED);
        ManagedRealmSnapshot.preflight(root,folder,request);
        return new Result(folder,true,seed);
    }
    public static int cli(String[] args){
        if(args.length!=7){System.err.println("Usage: --create-managed-world WORLD OWNER:PATH DIMENSION_TYPE GENERATOR SEED ASSETS");return 2;}
        try{
            String name=args[2];int colon=name.indexOf(':');if(colon<=0)throw new IOException("managed world requires namespace");
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            try(var save=SavedWorldStart.open(Path.of(args[1]))){
                var result=save.createManagedRealm(name.substring(0,colon),name,request,Path.of(args[6]));
                System.out.println((result.created()?"Created":"Opened")+" exact managed world "+result.folder()+" with seed "+result.seed());
            }return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Managed world creation refused: "+failure.getMessage());return 1;}
    }
}
