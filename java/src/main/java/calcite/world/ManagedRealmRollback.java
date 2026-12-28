package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Cold local native replacement order with recoverable exact cuts. Unlike
 * native cleanup, the previous world remains a separately owned backup.
 * No provider, managed generation receipt, live world, or guest admission. */
public final class ManagedRealmRollback {
    private ManagedRealmRollback(){}
    public record Result(Path previous,Path restored){}
    enum Phase { PREPARED, PREVIOUS_MOVED, REPLACEMENT_MOVED }
    @FunctionalInterface interface Cut {void reached(Phase phase)throws IOException;}
    private static final int MAX_MANIFEST=16<<20;
    private static String uuid(String id)throws IOException{
        try{if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();return id;}
        catch(IllegalArgumentException e){throw new IOException("expected exact lowercase snapshot UUID",e);}
    }
    private static String key(String name){return SavedWorldWritePlan.digest(name.getBytes(StandardCharsets.US_ASCII));}
    private static Path work(Path root){return root.resolve(".calcite-java-world-rollbacks");}
    private static Path pending(Path root,String name){return work(root).resolve("pending-"+key(name));}
    static void requireNoPending(Path root,String name)throws IOException{
        if(Files.exists(work(root),NOFOLLOW_LINKS)&&!Files.isDirectory(work(root),NOFOLLOW_LINKS))
            throw new IOException("rollback storage is not a real directory");
        ManagedRealmSnapshot.absent(pending(root,name));
    }
    private static void noManagedJournal(Path root,String name)throws IOException{
        // A level-34 intent may refer to an external journal that cannot be
        // safely retired by this unjournaled operation. Even a nonjournaled
        // stage receipt cannot be made stale by a world directory replacement.
        Path receipts=root.resolve(".calcite-java-managed-stages");
        if(Files.exists(receipts,NOFOLLOW_LINKS)){
            if(!Files.isDirectory(receipts,NOFOLLOW_LINKS))throw new IOException("invalid managed stage root");
            ManagedRealmSnapshot.absent(receipts.resolve(key(name)+".txt"));
            ManagedRealmSnapshot.absent(receipts.resolve(key(name)+".txt.full"));
        }
    }
    private static void directory(Path dir)throws IOException{
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("expected real rollback directory: "+dir.getFileName());
    }
    private static byte[] read(Path path)throws IOException{
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>MAX_MANIFEST)
            throw new IOException("invalid rollback manifest");
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            var image=in.readNBytes(MAX_MANIFEST+1);
            if(image.length>MAX_MANIFEST)throw new IOException("rollback manifest too large");
            return image;
        }
    }
    private static void durable(Path path,byte[] bytes)throws IOException{
        if(bytes.length>MAX_MANIFEST)throw new IOException("rollback manifest too large");
        Files.write(path,bytes,StandardOpenOption.CREATE_NEW,NOFOLLOW_LINKS);
        try(var ch=FileChannel.open(path,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){ch.force(true);}
    }
    private static byte[] exact(Path root,Path world,String name,CompoundTag request)throws IOException{
        directory(world);return ManagedRealmSnapshot.exactManifest(root,world,name,request);
    }
    private static void equal(byte[] expected,byte[] actual,String what)throws IOException{
        if(!Arrays.equals(expected,actual))throw new IOException(what+" differs from exact manifest");
    }
    private static void move(Path from,Path to)throws IOException{
        ManagedRealmSnapshot.absent(to);
        Files.move(from,to,StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(from.getParent());
        if(!from.getParent().equals(to.getParent()))RescueFilesystem.syncDirectory(to.getParent());
    }
    private static void cut(Cut witness,Phase phase)throws IOException{if(witness!=null)witness.reached(phase);}
    private static Path snapshot(Path root,String id)throws IOException{
        var base=root.resolve(".calcite-java-world-snapshots");
        directory(base);var snap=base.resolve("snapshot-"+uuid(id));directory(snap);
        try(var names=Files.list(snap)){
            if(!new HashSet<>(names.map(p->p.getFileName().toString()).toList()).equals(Set.of("world","manifest.tsv")))
                throw new IOException("snapshot contains foreign files");
        }
        directory(snap.resolve("world"));return snap;
    }
    static Result run(Path root,Path target,String name,CompoundTag request,String snapshotId,boolean resume,
            FileLock lease,Cut witness)throws IOException{
        if(!lease.isValid()||lease.isShared())throw new IOException("managed rollback requires exclusive world lease");
        noManagedJournal(root,name);
        // Even recovery has to prove the real known namespace parent before
        // placing a replacement at the previous target.
        for(Path at=target.getParent();!at.equals(root);at=at.getParent()){
            directory(at);ManagedRealmSnapshot.absent(at.resolve("calcite-world.dat"));
        }
        ManagedRealmSnapshot.absent(root.resolve(".calcite-world-ops"));
        Path pending=pending(root,name),base=work(root);
        var snap=snapshot(root,snapshotId);
        byte[] wanted=read(snap.resolve("manifest.tsv"));
        if(!new String(wanted,StandardCharsets.US_ASCII).startsWith("calcite java managed realm snapshot v2\n"))
            throw new IOException("rollback requires an exact unjournaled v2 snapshot; legacy or journaled snapshots are not supported");
        equal(wanted,exact(root,snap.resolve("world"),name,request),"retained snapshot");
        if(!resume){
            requireNoPending(root,name);
            byte[] before=exact(root,target,name,request);
            try{Files.createDirectory(base);RescueFilesystem.syncDirectory(root);}
            catch(FileAlreadyExistsException already){directory(base);}
            String id=UUID.randomUUID().toString();
            Path tx=base.resolve(".preparing-"+id);
            Files.createDirectory(tx);RescueFilesystem.syncDirectory(base);
            // No live file is moved here. An interrupted prepare can only
            // retain this isolated directory, never strand the live target.
            equal(wanted,ManagedRealmSnapshot.copyExact(root,snap.resolve("world"),tx.resolve("replacement"),name,request),"staged replacement");
            durable(tx.resolve("before.tsv"),before);durable(tx.resolve("replacement.tsv"),wanted);
            durable(tx.resolve("intent"),(name+"\n"+snapshotId+"\n"+id+"\n").getBytes(StandardCharsets.US_ASCII));
            RescueFilesystem.syncDirectory(tx);
            equal(before,exact(root,target,name,request),"live world before switch");
            equal(wanted,exact(root,snap.resolve("world"),name,request),"snapshot before switch");
            move(tx,pending);cut(witness,Phase.PREPARED);
        }
        directory(base);directory(pending);
        var words=new String(read(pending.resolve("intent")),StandardCharsets.US_ASCII).split("\n",-1);
        if(words.length!=4||!words[0].equals(name)||!words[1].equals(snapshotId)||!words[3].isEmpty())
            throw new IOException("pending rollback belongs to another exact world/snapshot");
        String txId=uuid(words[2]);
        Path previous=pending.resolve("previous"),replacement=pending.resolve("replacement");
        byte[] before=read(pending.resolve("before.tsv"));
        equal(wanted,read(pending.resolve("replacement.tsv")),"transaction replacement");
        try(var names=Files.list(pending)){
            var keys=names.map(p->p.getFileName().toString()).collect(java.util.stream.Collectors.toSet());
            if(!Set.of("before.tsv","replacement.tsv","intent","previous","replacement").containsAll(keys))
                throw new IOException("pending rollback contains foreign files");
        }
        boolean live=Files.exists(target,NOFOLLOW_LINKS),old=Files.exists(previous,NOFOLLOW_LINKS),
                staged=Files.exists(replacement,NOFOLLOW_LINKS);
        if(!old&&live&&staged){
            equal(before,exact(root,target,name,request),"live world");
            equal(wanted,exact(root,replacement,name,request),"staged replacement");
            move(target,previous);cut(witness,Phase.PREVIOUS_MOVED);live=false;old=true;
        }
        if(old&&!live&&staged){
            equal(before,exact(root,previous,name,request),"retained previous world");
            equal(wanted,exact(root,replacement,name,request),"staged replacement");
            move(replacement,target);cut(witness,Phase.REPLACEMENT_MOVED);live=true;staged=false;
        }
        if(!old||!live||staged)throw new IOException("ambiguous rollback cut; previous data retained");
        equal(before,exact(root,previous,name,request),"retained previous world");
        equal(wanted,exact(root,target,name,request),"restored world");
        equal(wanted,exact(root,snap.resolve("world"),name,request),"retained source snapshot");
        noManagedJournal(root,name);
        Path published=base.resolve("rollback-"+txId);
        move(pending,published);
        return new Result(published.resolve("previous"),target);
    }
    public static int cli(String[] args){
        if(args.length!=7){System.err.println("Usage: --rollback-managed-world|--resume-managed-world-rollback WORLD OWNER:PATH TYPE GENERATOR SEED SNAPSHOT_UUID");return 2;}
        try{
            String name=args[2];int colon=name.indexOf(':');if(colon<=0)throw new IOException("managed world requires namespace");
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            try(var save=SavedWorldStart.open(Path.of(args[1]))){
                var result=save.rollbackManagedRealm(name.substring(0,colon),name,request,args[6],args[0].startsWith("--resume-"));
                System.out.println("Managed rollback restored "+result.restored()+"; previous world retained: "+result.previous());
            }
            return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Managed rollback refused: "+failure.getMessage());return 1;}
    }
}
