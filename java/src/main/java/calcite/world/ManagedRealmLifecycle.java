package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static calcite.world.ManagedRealmRollback.*;

/** Exact cold lifecycle for the bounded local managed stage and unjournaled
 * delete. No external provider, live/guest handle or irreversible deletion.
 * Journal and world changes share one pending owner; archived files cannot
 * be replayed by the old named journal after the owner is released. */
public final class ManagedRealmLifecycle {
    private ManagedRealmLifecycle(){}
    public record Result(Path archive,Optional<Path> restored){}
    enum Phase { PREPARED, JOURNAL_ARCHIVED, WORLD_ARCHIVED, AFTER_SWITCH }
    @FunctionalInterface interface Cut {void reached(Phase phase)throws IOException;}
    private static String hash(byte[] b){return SavedWorldWritePlan.digest(b);}
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static String text(byte[] b){return new String(b,StandardCharsets.US_ASCII);}
    private static SortedMap<String,String> table(Path file)throws IOException{
        var rows=new TreeMap<String,String>();
        for(String line:text(read(file)).split("\n")){
            if(line.isEmpty())continue;
            String[] p=line.split("\t",-1);
            if(p.length!=2||!p[1].matches("[0-9a-f]{64}")||rows.putIfAbsent(p[0],p[1])!=null)
                throw new IOException("invalid managed lifecycle inventory");
        }
        return rows;
    }
    private static byte[] table(Map<String,String> rows){
        var s=new StringBuilder();rows.forEach((k,v)->s.append(k).append('\t').append(v).append('\n'));return ascii(s.toString());
    }
    private static Set<String> names(Path dir)throws IOException{
        directory(dir);try(var files=Files.list(dir)){
            return new HashSet<>(files.map(p->p.getFileName().toString()).toList());
        }
    }
    private static byte[] plainSnapshot(Path root,Path snap,String name,CompoundTag request,boolean journaled)throws IOException{
        byte[] plain=exact(root,snap.resolve("world"),name,request);
        equal(journaled?ManagedRealmSnapshot.journaledManifest(plain):plain,read(snap.resolve("manifest.tsv")),"exact lifecycle snapshot");
        return plain;
    }
    private static void checkJournalPath(Path root,Path journal)throws IOException{
        if(journal.startsWith(root)||root.startsWith(journal))throw new IOException("lifecycle requires separate named journal");
        for(Path at=journal;at!=null;at=at.getParent())directory(at);
    }
    private static void verifyHash(Path path,String expected)throws IOException{
        if(!expected.equals(hash(read(path))))throw new IOException("managed lifecycle bytes changed: "+path.getFileName());
    }
    private static boolean archiveCheck(Path from,Path to,String digest)throws IOException{
        boolean source=Files.exists(from,NOFOLLOW_LINKS),archive=Files.exists(to,NOFOLLOW_LINKS);
        if(source==archive)throw new IOException("ambiguous archive file: "+from.getFileName());
        verifyHash(source?from:to,digest);return source;
    }
    private static void archiveFile(Path from,Path to,String digest)throws IOException{
        if(archiveCheck(from,to,digest))move(from,to);
    }
    private static void checkRemaining(Set<String> expected,Path from,Path to)throws IOException{
        var live=names(from);var saved=names(to);
        if(!Collections.disjoint(live,saved))throw new IOException("duplicate archive input");
        live.addAll(saved);
        if(!live.equals(expected))throw new IOException("foreign or missing archive inputs");
    }
    private static void witness(Cut cut,Phase phase)throws IOException{if(cut!=null)cut.reached(phase);}
    private static Map<String,String> ownedSnapshots(Path root,String name,CompoundTag request)throws IOException{
        var out=new TreeMap<String,String>();Path snaps=root.resolve(".calcite-java-world-snapshots");
        if(!Files.exists(snaps,NOFOLLOW_LINKS))return out;
        for(String leaf:names(snaps)){
            if(!leaf.startsWith("snapshot-"))throw new IOException("snapshot staging conflict");
            var snap=snapshot(root,leaf.substring(9));byte[] manifest=read(snap.resolve("manifest.tsv"));
            var lines=text(manifest).split("\n",3);
            if(lines.length<3||!lines[1].startsWith("world="))throw new IOException("unrecognized snapshot manifest");
            if(!lines[1].equals("world="+name))continue;
            boolean j=lines[0].equals("calcite java managed realm snapshot v2 journaled");
            plainSnapshot(root,snap,name,request,j);
            if(out.size()>=128)throw new IOException("too many managed snapshots for one operation");
            out.put(leaf,hash(manifest));
        }
        return out;
    }
    static Result run(Path root,Path target,String name,CompoundTag request,String snapshotId,boolean delete,
            boolean resume,ChunkPos center,Path rawJournal,FileLock lease,Cut cut)throws IOException{
        if(!lease.isValid()||lease.isShared())throw new IOException("managed lifecycle requires exclusive world lease");
        boolean journaled=rawJournal!=null;
        if(!delete&&!journaled||journaled!=(center!=null)||delete!=(snapshotId==null))
            throw new IOException("invalid managed lifecycle mode");
        for(Path at=target.getParent();!at.equals(root);at=at.getParent()){
            directory(at);ManagedRealmSnapshot.absent(at.resolve("calcite-world.dat"));
        }
        ManagedRealmSnapshot.absent(root.resolve(".calcite-world-ops"));
        Path journal=journaled?rawJournal.toAbsolutePath().normalize():null;
        if(journaled)checkJournalPath(root,journal);
        else noManagedJournal(root,name);
        String mode=delete?"delete":"rollback",binding=journaled?hash(journal.toString().getBytes(StandardCharsets.UTF_8))+":"+center.x()+":"+center.z():"none";
        Path base=work(root),pending=pending(root,name),snap=delete?null:snapshot(root,snapshotId);
        byte[] wanted=delete?new byte[0]:plainSnapshot(root,snap,name,request,true);
        Path stages=root.resolve(".calcite-java-managed-stages"),stage=stages.resolve(key(name)+".txt"),full=stage.resolveSibling(stage.getFileName()+".full");
        if(!resume){
            requireNoPending(root,name);
            ManagedRealmSnapshot.preflight(root,target,request);
            try{Files.createDirectory(base);RescueFilesystem.syncDirectory(root);}
            catch(FileAlreadyExistsException already){directory(base);}
            var snapshots=delete?ownedSnapshots(root,name,request):Map.<String,String>of();
            var logs=new TreeMap<String,String>();
            String stageDigest="none",fullDigest="none";boolean keepFull=false;
            if(journaled){
                if(!Files.getFileStore(base).equals(Files.getFileStore(journal)))throw new IOException("journal archive requires same filesystem");
                var j=ManagedRealmPartialChunks.flushForLifecycle(root,target,name,request,journal,center,lease,true);
                if(!names(journal).equals(j.logs().keySet()))throw new IOException("foreign journal directory contents");
                for(var row:j.logs().entrySet())logs.put(row.getKey(),hash(row.getValue()));
                stageDigest=hash(read(j.stageReceipt()));
                if(Files.exists(j.fullReceipt(),NOFOLLOW_LINKS))fullDigest=hash(read(j.fullReceipt()));
                if(!delete)keepFull=j.fullSnapshot(snap.resolve("world"));
                j.verify();
            }
            byte[] before=exact(root,target,name,request);
            String txId=UUID.randomUUID().toString();Path tx=base.resolve(".preparing-"+txId);
            Files.createDirectory(tx);RescueFilesystem.syncDirectory(base);
            Files.createDirectory(tx.resolve("journal"));Files.createDirectory(tx.resolve("receipts"));Files.createDirectory(tx.resolve("snapshots"));
            if(!delete)equal(wanted,ManagedRealmSnapshot.copyExact(root,snap.resolve("world"),tx.resolve("replacement"),name,request),"staged journaled rollback");
            durable(tx.resolve("before.tsv"),before);durable(tx.resolve("replacement.tsv"),wanted);
            durable(tx.resolve("logs.tsv"),table(logs));durable(tx.resolve("snapshots.tsv"),table(snapshots));
            durable(tx.resolve("intent"),ascii(String.join("\n",mode,name,delete?"none":snapshotId,binding,txId,stageDigest,fullDigest,Boolean.toString(keepFull),"")));
            for(String leaf:List.of("journal","receipts","snapshots"))RescueFilesystem.syncDirectory(tx.resolve(leaf));
            RescueFilesystem.syncDirectory(tx);
            equal(before,exact(root,target,name,request),"pre-switch world");
            move(tx,pending);witness(cut,Phase.PREPARED);
        }
        directory(base);directory(pending);
        var words=text(read(pending.resolve("intent"))).split("\n",-1);
        if(words.length!=9||!words[0].equals(mode)||!words[1].equals(name)||!words[2].equals(delete?"none":snapshotId)
                ||!words[3].equals(binding)||!words[8].isEmpty()||!Set.of("true","false").contains(words[7]))
            throw new IOException("different pending managed lifecycle operation");
        String txId=uuid(words[4]);boolean keepFull=Boolean.parseBoolean(words[7]);
        String stageDigest=words[5],fullDigest=words[6];
        byte[] before=read(pending.resolve("before.tsv"));
        equal(wanted,read(pending.resolve("replacement.tsv")),"pending replacement");
        Path old=pending.resolve("previous"),replacement=pending.resolve("replacement"),oldLogs=pending.resolve("journal"),
                oldReceipts=pending.resolve("receipts"),oldSnapshots=pending.resolve("snapshots");
        if(!Set.of("before.tsv","replacement.tsv","intent","previous","replacement","journal","receipts","snapshots","logs.tsv","snapshots.tsv").containsAll(names(pending)))
            throw new IOException("foreign pending lifecycle contents");
        var logs=table(pending.resolve("logs.tsv"));var snapshots=table(pending.resolve("snapshots.tsv"));
        if(journaled){
            if(!stageDigest.matches("[0-9a-f]{64}")||!fullDigest.equals("none")&&!fullDigest.matches("[0-9a-f]{64}")
                    ||keepFull&&fullDigest.equals("none")||logs.keySet().stream().anyMatch(k->!k.matches("journal-[0-9]+\\.bin")))
                throw new IOException("invalid journal archive intent");
            directory(stages);checkRemaining(logs.keySet(),journal,oldLogs);
            Set<String> allowed=new HashSet<>();
            if(delete)allowed.add("stage");if(!fullDigest.equals("none")&&(delete||!keepFull))allowed.add("full");
            if(!allowed.containsAll(names(oldReceipts)))throw new IOException("foreign lifecycle receipt archive");
            // Outgoing physical world is proven before any archive moves.
            equal(before,exact(root,Files.exists(old,NOFOLLOW_LINKS)?old:target,name,request),"outgoing world");
            if(!delete)verifyHash(stage,stageDigest);
            if(delete)archiveCheck(stage,oldReceipts.resolve("stage"),stageDigest);
            if(fullDigest.equals("none"))ManagedRealmSnapshot.absent(full);
            else if(delete||!keepFull)archiveCheck(full,oldReceipts.resolve("full"),fullDigest);
            else verifyHash(full,fullDigest);
            for(var row:logs.entrySet())archiveCheck(journal.resolve(row.getKey()),oldLogs.resolve(row.getKey()),row.getValue());
            if(delete)archiveFile(stage,oldReceipts.resolve("stage"),stageDigest);
            if(!fullDigest.equals("none")&&(delete||!keepFull))archiveFile(full,oldReceipts.resolve("full"),fullDigest);
            for(var row:logs.entrySet())archiveFile(journal.resolve(row.getKey()),oldLogs.resolve(row.getKey()),row.getValue());
            if(!names(journal).isEmpty())throw new IOException("journal changed during logical retirement");
        }else if(!logs.isEmpty()||!stageDigest.equals("none")||!fullDigest.equals("none")||keepFull)
            throw new IOException("unexpected journal archive in unjournaled lifecycle");
        witness(cut,Phase.JOURNAL_ARCHIVED);
        boolean live=Files.exists(target,NOFOLLOW_LINKS),archived=Files.exists(old,NOFOLLOW_LINKS),
                staged=Files.exists(replacement,NOFOLLOW_LINKS);
        if(!archived&&live&&(delete?!staged:staged)){
            equal(before,exact(root,target,name,request),"live outgoing world");
            if(!delete)equal(wanted,exact(root,replacement,name,request),"prepared replacement");
            move(target,old);witness(cut,Phase.WORLD_ARCHIVED);live=false;archived=true;
        }
        if(!delete&&archived&&!live&&staged){
            equal(before,exact(root,old,name,request),"archived previous");
            equal(wanted,exact(root,replacement,name,request),"prepared replacement");
            move(replacement,target);live=true;staged=false;
        }
        if(!archived||live==delete||staged)throw new IOException("ambiguous managed world lifecycle cut");
        equal(before,exact(root,old,name,request),"archived previous");
        if(!delete)equal(wanted,exact(root,target,name,request),"restored world");
        else{
            Path active=root.resolve(".calcite-java-world-snapshots");
            if(!snapshots.keySet().containsAll(names(oldSnapshots)))throw new IOException("foreign archived snapshot");
            for(var row:snapshots.entrySet()){
                if(!row.getKey().startsWith("snapshot-"))throw new IOException("invalid snapshot archive name");
                uuid(row.getKey().substring(9));
                Path from=active.resolve(row.getKey()),to=oldSnapshots.resolve(row.getKey());
                boolean original=Files.exists(from,NOFOLLOW_LINKS),saved=Files.exists(to,NOFOLLOW_LINKS);
                if(original==saved)throw new IOException("ambiguous snapshot archive");
                Path at=original?from:to;directory(at);
                verifyHash(at.resolve("manifest.tsv"),row.getValue());
                byte[] manifest=read(at.resolve("manifest.tsv"));
                plainSnapshot(root,at,name,request,text(manifest).startsWith("calcite java managed realm snapshot v2 journaled\n"));
                if(original)move(from,to);
            }
            if(!ownedSnapshots(root,name,request).isEmpty())throw new IOException("new snapshot appeared during deletion");
        }
        witness(cut,Phase.AFTER_SWITCH);
        if(journaled&&!names(journal).isEmpty())throw new IOException("stale journal reappeared");
        Path finished=base.resolve(mode+"-"+txId);move(pending,finished);
        return new Result(finished,delete?Optional.empty():Optional.of(target));
    }
    public static boolean accepts(String s){
        return Set.of("--rollback-managed-world-journaled","--resume-managed-world-rollback-journaled",
                "--delete-managed-world","--resume-managed-world-delete","--delete-managed-world-journaled",
                "--resume-managed-world-delete-journaled").contains(s);
    }
    public static int cli(String[] args){
        boolean delete=args[0].contains("delete"),journaled=args[0].endsWith("-journaled"),resume=args[0].startsWith("--resume-");
        int first=delete?6:7;
        if(args.length!=first+(journaled?3:0)){
            System.err.println("Usage: managed world lifecycle WORLD OWNER:PATH TYPE GENERATOR SEED [SNAPSHOT_UUID] [X Z JOURNAL_DIR]");return 2;
        }
        try{
            String name=args[2];int colon=name.indexOf(':');if(colon<=0)throw new IOException("managed world requires namespace");
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            try(var save=SavedWorldStart.open(Path.of(args[1]))){
                var result=save.managedRealmLifecycle(name.substring(0,colon),name,request,delete?null:args[6],delete,resume,
                        journaled?new ChunkPos(Integer.parseInt(args[first]),Integer.parseInt(args[first+1])):null,journaled?Path.of(args[first+2]):null);
                System.out.println("Managed lifecycle complete; previous bytes retained: "+result.archive());
            }return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Managed lifecycle refused: "+failure.getMessage());return 1;}
    }
}
