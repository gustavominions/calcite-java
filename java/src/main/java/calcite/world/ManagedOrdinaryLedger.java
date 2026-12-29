package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Private ordinary resident save-intent, not a native game-data file.
 * Each actual ItemEntityAnvil batch records exact whole owned before/after
 * images before its shared rescue append. An old or invented journal is
 * not an authority over the current physical rows. */
final class ManagedOrdinaryLedger {
    private final Path current,pending,entities,clock,region;
    private final ChunkPos center;
    private final Set<ChunkPos> allowed;
    private final Set<String> labels;
    private Map<String,String> committed;
    private record Intent(Map<String,String> before,Map<String,String> after,Set<String> emitted){}
    private Intent intent;
    private boolean begun;
    private final boolean borderMode;
    private final int minY,maxY;
    private static final Set<String> HOSTILES=Set.of("minecraft:zombie","minecraft:blaze","minecraft:slime");
    private static final Set<String> HOSTILE_FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","Health","NoAI","NoGravity","Invulnerable","PersistenceRequired","OnGround","Silent","LeftHanded","IsBaby","Fire","HurtTime","DeathTime","fall_distance","current_impulse_context_reset_grace_time");
    private static final Set<String> ANIMALS=Set.of("minecraft:cow","minecraft:pig","minecraft:sheep","minecraft:mooshroom","minecraft:chicken");
    static String label(ChunkPos at){return at.x()+","+at.z();}
    static String terrainLabel(ChunkPos at){return "terrain:"+label(at);}
    static String digest(byte[] raw){return raw==null?"-":SavedWorldWritePlan.digest(raw);}
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static String text(byte[] raw){return new String(raw,StandardCharsets.US_ASCII);}
    private static boolean validDigest(String s){return s.equals("-")||s.matches("[0-9a-f]{64}");}
    private static int number(Tag tag,int otherwise)throws IOException{
        if(tag==null)return otherwise;
        Number value=ChunkSidecarNbt.number(tag);
        if(value==null||value instanceof Float||value instanceof Double||value.longValue()>Integer.MAX_VALUE||value.longValue()<Integer.MIN_VALUE)
            throw new IOException("invalid ordinary resident scalar");
        return value.intValue();
    }
    private static double coordinate(ListTag v,int index)throws IOException{
        if(v==null||v.elementType()!=6||v.elements().size()!=3)throw new IOException("invalid ordinary resident vector");
        double result=((DoubleTag)v.elements().get(index)).value();
        if(!Double.isFinite(result))throw new IOException("nonfinite ordinary resident vector");return result;
    }
    private static boolean plainBoolean(Tag tag){return tag==null||tag instanceof ByteTag b&&(b.value()==0||b.value()==1);}
    private static boolean zero(Tag tag){return tag==null||ChunkSidecarNbt.number(tag)!=null&&ChunkSidecarNbt.number(tag).doubleValue()==0;}
    private static void plainHostile(Map<String,Tag> f)throws IOException{
        if(!HOSTILE_FIELDS.containsAll(f.keySet())||!new ByteTag((byte)1).equals(f.get("NoAI"))||!new ByteTag((byte)1).equals(f.get("Invulnerable"))||
                !(f.get("Health") instanceof FloatTag health)||!Float.isFinite(health.value())||health.value()<=0||health.value()>20||
                !(f.get("Motion") instanceof ListTag)||!(f.get("Rotation") instanceof ListTag rot&&rot.elementType()==5&&rot.elements().size()==2&&
                    rot.elements().stream().allMatch(t->t instanceof FloatTag a&&Float.isFinite(a.value()))))
            throw new IOException("unsupported ordinary managed hostile body");
        for(String key:List.of("NoGravity","PersistenceRequired","OnGround","Silent","LeftHanded"))if(!plainBoolean(f.get(key)))
            throw new IOException("invalid ordinary managed hostile flag");
        for(String key:List.of("IsBaby","Fire","HurtTime","DeathTime","fall_distance","current_impulse_context_reset_grace_time"))if(!zero(f.get(key)))
            throw new IOException("unsupported ordinary managed hostile active effect");
    }
    private static List<CompoundTag> rows(ChunkPos at,byte[] raw)throws IOException{
        var tag=NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag();
        if(!(tag instanceof CompoundTag root))throw new IOException("invalid resident document");
        var data=EntityChunkData.readCurrent(at,root);
        if(data.placement()!=EntityChunkData.Placement.RIGHT||!data.diagnostics().isEmpty())
            throw new IOException("foreign resident storage slot");
        var list=root.children().get("Entities");
        if(list!=null&&(!(list instanceof ListTag values)||values.elements().size()!=data.entities().size()))
            throw new IOException("unsupported resident storage row");
        return data.entities();
    }
    /** Known body types routed through the existing ordinary owner. Gravity,
     * position, velocity, merge/delete and already-owned isolated stock goals may change.
     * No riders, player ownership, hostile attacks, breeding or block edits. */
    record Families(boolean hostiles,boolean slime){}
    private Families validateRoster(Map<ChunkPos,byte[]> images)throws IOException{
        var uuids=new HashSet<String>();int count=0,mobs=0,slimes=0;boolean hostiles=false;
        for(var entry:images.entrySet()){
            var bodies=rows(entry.getKey(),entry.getValue());
            for(var row:bodies){
                var f=row.children();
                if(++count>64||!(f.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4||
                        !uuids.add(Arrays.toString(uuid.value()))||!(f.get("id") instanceof StringTag type)
                        ||f.containsKey("Passengers")||f.containsKey("Vehicle")||f.containsKey("Owner")||f.containsKey("Thrower"))
                    throw new IOException("unsupported or duplicate ordinary managed resident");
                if(!(f.get("Pos") instanceof ListTag pos))throw new IOException("ordinary resident missing position");
                double x=coordinate(pos,0),y=coordinate(pos,1),z=coordinate(pos,2);
                if(!ChunkPos.containing(x,z).equals(entry.getKey())||y<minY||y>=maxY)
                    throw new IOException("ordinary resident outside its owned column");
                if(f.get("Motion") instanceof ListTag motion){
                    for(int i=0;i<3;i++)if(Math.abs(coordinate(motion,i))>4)throw new IOException("ordinary resident velocity outside bounded cut");
                }else if(f.containsKey("Motion"))throw new IOException("invalid resident motion");
                var kind=type.value();
                if(kind.equals("minecraft:item")){
                    if(!(f.get("Item") instanceof CompoundTag item))throw new IOException("ordinary item missing stack");
                    var stack=StockItemData.fromSavedPlay(item);
                    if(stack.status()!=StockItemData.Read.DecodedStatus.OK||stack.stack()==null)throw new IOException("unknown ordinary item");
                    int age=number(f.get("Age"),0),pickup=number(f.get("PickupDelay"),0);
                    if(age<-32768||age>=6000||pickup<0||pickup>32767)throw new IOException("invalid ordinary item age/delay");
                }else if(kind.equals("minecraft:experience_orb")){
                    if(number(f.get("Value"),0)<=0||number(f.get("Count"),1)<=0||number(f.get("Age"),0)>=6000)
                        throw new IOException("invalid ordinary orb");
                }else if(HOSTILES.contains(kind)){
                    if(region!=null)throw new IOException("adopted Overworld requires existing passive resident bodies");
                    mobs++;hostiles=true;
                    if(kind.equals("minecraft:slime")){
                        slimes++;
                        // Same native cube admission (actual dry geometry is
                        // checked later by the held resident owner). The current
                        // invulnerable single-cube control must stay isolated.
                        if(!calcite.runtime.LiveItemEntities.managedStockSlime(row)||bodies.size()!=1)
                            throw new IOException("unsupported managed isolated stock cube");
                    }else plainHostile(f);
                }else if(ANIMALS.contains(kind)){
                    mobs++;
                    var health=ChunkSidecarNbt.number(f.get("Health"));
                    if(health!=null&&(!Double.isFinite(health.doubleValue())||health.doubleValue()<=0)||
                            number(f.get("InLove"),0)!=0||number(f.get("DeathTime"),0)!=0||f.containsKey("Brain")||
                            f.containsKey("active_effects")||f.containsKey("equipment")||
                            kind.equals("minecraft:chicken")&&number(f.get("EggLayTime"),0)<120)
                        throw new IOException("ordinary managed animal has unsupported active lifecycle");
                }else throw new IOException("unsupported ordinary managed resident "+kind);
            }
        }
        if(slimes>0&&(slimes!=1||mobs!=1||count!=1))throw new IOException("managed stock cube requires isolated resident owner");
        return new Families(hostiles,slimes!=0);
    }
    static ManagedOrdinaryLedger open(Path receipt,Path entities,Path clock,ChunkPos center,Set<ChunkPos> allowed,boolean known,boolean borderMode,Path region)throws IOException{
        Path current=receipt.resolveSibling(receipt.getFileName()+".ordinary"),pending=current.resolveSibling(current.getFileName()+".pending");
        var ledger=new ManagedOrdinaryLedger(current,pending,entities,clock,center,allowed,borderMode,region);
        var physical=ledger.physical();
        if(!Files.exists(current,NOFOLLOW_LINKS)){
            if(known||Files.exists(pending,NOFOLLOW_LINKS))throw new IOException("missing ordinary managed committed identity");
            ledger.entityImages();ledger.atomic(current,ledger.encode(physical),false);
        }
        ledger.committed=ledger.parseCurrent(ManagedRealmRollback.read(current));
        if(Files.exists(pending,NOFOLLOW_LINKS)){
            ledger.intent=ledger.parseIntent(ManagedRealmRollback.read(pending));
            if(!ledger.committed.equals(ledger.intent.before)&&!ledger.committed.equals(ledger.intent.after))
                throw new IOException("ordinary managed intent differs from committed state");
            ledger.checkCut(physical);
        }else{
            ledger.entityImages();
            if(!ledger.committed.equals(physical))throw new IOException("ordinary managed physical source changed");
        }
        return ledger;
    }
    private ManagedOrdinaryLedger(Path current,Path pending,Path entities,Path clock,ChunkPos center,Set<ChunkPos> allowed,boolean borderMode,Path region){
        this.current=current;this.pending=pending;this.entities=entities;this.clock=clock;this.center=center;this.allowed=allowed;this.borderMode=borderMode;this.region=region;
        this.minY=region==null?0:-64;this.maxY=region==null?256:320;
        var keys=new TreeSet<String>();for(var at:allowed){keys.add(label(at));if(region!=null)keys.add(terrainLabel(at));}keys.add("clock");
        this.labels=Collections.unmodifiableSet(keys);
    }
    static void requireRainEmptyRoster(Path entities,ChunkPos center,Set<ChunkPos> allowed)throws IOException{
        for(var row:ManagedRuntimeLease.physicalRows(entities,center,allowed).entrySet())
            if(!rows(row.getKey(),row.getValue()).isEmpty())throw new IOException("frozen managed rain requires physically empty resident roster");
    }
    private Map<ChunkPos,byte[]> entityImages()throws IOException{
        var images=ManagedRuntimeLease.physicalRows(entities,center,allowed);validateRoster(images);return images;
    }
    Families families()throws IOException{return validateRoster(ManagedRuntimeLease.physicalRows(entities,center,allowed));}
    private Map<ChunkPos,byte[]> terrain()throws IOException{
        if(region==null)return Map.of();var rows=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!rows.keySet().equals(allowed))throw new IOException("adopted physical terrain cut incomplete");return rows;
    }
    private Map<String,String> state(Map<ChunkPos,byte[]> images,byte[] clockImage,Map<ChunkPos,byte[]> terrain)throws IOException{
        if(clockImage!=null)ManagedResidentBank.local(clockImage);
        var state=new TreeMap<String,String>();for(var at:allowed)state.put(label(at),digest(images.get(at)));
        if(region!=null)for(var at:allowed)state.put(terrainLabel(at),digest(terrain.get(at)));
        state.put("clock",digest(clockImage));return Collections.unmodifiableMap(state);
    }
    // During a physical multi-column cut the source and destination may
    // temporarily contain the same UUID. Match exact known slot hashes first;
    // only a complete before/after roster is semantically validated.
    Map<String,String> physical()throws IOException{return state(ManagedRuntimeLease.physicalRows(entities,center,allowed),
            WorldTimeFiles.Image.capture(clock).bytes(),terrain());}
    private void atomic(Path target,byte[] bytes,boolean replace)throws IOException{
        Path temp=target.resolveSibling(target.getFileName()+".prepare-"+UUID.randomUUID());
        ManagedRealmRollback.durable(temp,bytes);
        if(replace)Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        else ManagedRealmRollback.move(temp,target);
        RescueFilesystem.syncDirectory(target.getParent());
    }
    private void verifyCommitted()throws IOException{
        if(!committed.equals(parseCurrent(ManagedRealmRollback.read(current))))
            throw new IOException("ordinary managed committed witness changed");
    }
    private byte[] encode(Map<String,String> state){
        var out=new StringBuilder("ordinary resident v1\n");for(String k:labels)out.append(k).append('\t').append(state.get(k)).append('\n');return ascii(out.toString());
    }
    private Map<String,String> parseCurrent(byte[] bytes)throws IOException{
        var lines=text(bytes).split("\n",-1);var state=new TreeMap<String,String>();
        if(lines.length!=labels.size()+2||!lines[0].equals("ordinary resident v1")||!lines[lines.length-1].isEmpty())
            throw new IOException("bad ordinary managed committed identity");
        for(int i=1;i<lines.length-1;i++){
            var f=lines[i].split("\t",-1);
            if(f.length!=2||!labels.contains(f[0])||!validDigest(f[1])||state.putIfAbsent(f[0],f[1])!=null)
                throw new IOException("bad ordinary managed committed row");
        }
        return Map.copyOf(state);
    }
    private byte[] encode(Intent i){
        var out=new StringBuilder("ordinary checkpoint v1\n");
        for(String k:labels)out.append(k).append('\t').append(i.before.get(k)).append('\t').append(i.after.get(k)).append('\t')
                .append(i.emitted.contains(k)?"1":"0").append('\n');
        return ascii(out.toString());
    }
    private Intent parseIntent(byte[] image)throws IOException{
        var lines=text(image).split("\n",-1);var before=new TreeMap<String,String>();var after=new TreeMap<String,String>();var emitted=new HashSet<String>();
        if(lines.length!=labels.size()+2||!lines[0].equals("ordinary checkpoint v1")||!lines[lines.length-1].isEmpty())
            throw new IOException("bad ordinary managed intent");
        for(int i=1;i<lines.length-1;i++){
            var f=lines[i].split("\t",-1);
            if(f.length!=4||!labels.contains(f[0])||!validDigest(f[1])||!validDigest(f[2])||
                    !Set.of("0","1").contains(f[3])||before.putIfAbsent(f[0],f[1])!=null)
                throw new IOException("bad ordinary managed intent row");
            after.put(f[0],f[2]);if(f[3].equals("1"))emitted.add(f[0]);else if(!f[1].equals(f[2]))
                throw new IOException("ordinary managed unstaged change");
        }
        if(emitted.isEmpty())throw new IOException("empty ordinary managed intent");
        return new Intent(Map.copyOf(before),Map.copyOf(after),Set.copyOf(emitted));
    }
    private void checkCut(Map<String,String> physical)throws IOException{
        for(String k:labels)if(!physical.get(k).equals(intent.before.get(k))&&!physical.get(k).equals(intent.after.get(k)))
            throw new IOException("ordinary managed physical slot is not an exact checkpoint cut");
    }
    void verifySource()throws IOException{
        verifyCommitted();
        if(intent!=null||begun||!committed.equals(physical()))throw new IOException("ordinary managed before-image changed");
    }
    /** Called at the real storage batch's durable journal boundary. */
    void begin(Map<ChunkPos,byte[]> compressed,byte[] clockImage)throws IOException{begin(compressed,clockImage,Map.of());}
    void begin(Map<ChunkPos,byte[]> compressed,byte[] clockImage,Map<ChunkPos,byte[]> terrainCompressed)throws IOException{
        begin(compressed,clockImage,terrainCompressed,null,false);
    }
    void begin(Map<ChunkPos,byte[]> compressed,byte[] clockImage,Map<ChunkPos,byte[]> terrainCompressed,CompoundTag ownedTime,boolean borderState)throws IOException{
        if(intent!=null||begun)throw new IOException("ordinary managed owner allows one drained checkpoint per session");
        verifyCommitted();ManagedRealmSnapshot.absent(pending);
        var images=new LinkedHashMap<>(entityImages());
        byte[] oldClock=WorldTimeFiles.Image.capture(clock).bytes();
        var terrain=new LinkedHashMap<>(terrain());var before=state(images,oldClock,terrain);
        if(!committed.equals(before))throw new IOException("ordinary managed before-image changed");
        var emitted=new HashSet<String>();
        for(var row:compressed.entrySet()){
            if(!allowed.contains(row.getKey()))throw new IOException("ordinary entity edit outside owned columns");
            if(row.getValue()==null)images.remove(row.getKey());
            else images.put(row.getKey(),AnvilCompression.DEFLATE.decompress(row.getValue()));
            emitted.add(label(row.getKey()));
        }
        for(var row:terrainCompressed.entrySet()){
            if(region==null||!allowed.contains(row.getKey())||row.getValue()==null||!terrain.containsKey(row.getKey()))
                throw new IOException("ordinary managed terrain update outside adopted source");
            terrain.put(row.getKey(),AnvilCompression.DEFLATE.decompress(row.getValue()));emitted.add(terrainLabel(row.getKey()));
        }
        if(clockImage!=null){
            var beforeClock=ManagedResidentBank.local(oldClock);var afterClock=ManagedResidentBank.local(clockImage);
            if(ownedTime==null)ManagedResidentBank.forward(beforeClock,afterClock,borderMode);
            else if(region==null||beforeClock==null||afterClock==null||!afterClock.data().equals(ownedTime)||
                    !(borderState?beforeClock.adoptionBorderBasis().equals(afterClock.adoptionBorderBasis()):
                            beforeClock.adoptionBasis(borderMode).equals(afterClock.adoptionBasis(borderMode))))
                throw new IOException("ordinary managed explicit local state differs from its staged owner");
            if(borderState)afterClock.canonicalBorder();
            emitted.add("clock");
        }
        if(emitted.isEmpty())throw new IOException("empty ordinary managed checkpoint");
        validateRoster(images);var after=state(images,clockImage==null?oldClock:clockImage,terrain);
        Intent next=new Intent(before,after,Set.copyOf(emitted));
        atomic(pending,encode(next),false);
        intent=next;begun=true;
    }
    Map<String,String> expected(Map<String,String> journal)throws IOException{
        var physical=physical();
        if(intent==null){
            if(!journal.isEmpty()||!committed.equals(physical))throw new IOException("unowned or stale ordinary managed journal");
            return committed;
        }
        checkCut(physical);
        if(!journal.isEmpty()){
            if(!journal.keySet().equals(intent.emitted))throw new IOException("incomplete ordinary managed journal batch");
            for(var field:journal.entrySet())if(!intent.after.get(field.getKey()).equals(field.getValue()))
                throw new IOException("ordinary managed journal differs from exact intended record");
            return intent.after;
        }
        if(physical.equals(intent.after))return intent.after;
        if(physical.equals(intent.before))return intent.before;
        throw new IOException("ordinary managed partial cut missing durable journal");
    }
    void recover(Map<String,String> expected)throws IOException{
        if(!expected.equals(physical()))throw new IOException("ordinary managed recovered images differ");
        entityImages();
        if(intent==null)return;
        finish(expected);
    }
    void retire()throws IOException{
        if(intent!=null){
            if(!intent.after.equals(physical()))throw new IOException("ordinary managed drain differs");
            entityImages();finish(intent.after);
        }
    }
    private void finish(Map<String,String> state)throws IOException{
        verifyCommitted();
        if(!Arrays.equals(ManagedRealmRollback.read(pending),encode(intent)))throw new IOException("ordinary managed pending witness changed");
        if(!committed.equals(state)){atomic(current,encode(state),true);committed=state;}
        // Preserve the exact historical intent as inert evidence; an old
        // live journal can never activate it again.
        ManagedRealmRollback.move(pending,pending.resolveSibling(pending.getFileName()+".archived-"+UUID.randomUUID()));intent=null;
    }
}
