package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PlayerStatisticsFiles;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Durable exact two-family intent, not a gameplay grant. Only an entirely
 * unpublished cut can currently be aborted; any partly published or changed
 * image retains the intent and refuses normal or declared world startup.
 * No path is read from the receipt: the world, Overworld MCA positions and
 * current UUID's two ordinary player files are the only possible targets.
 */
final class DeclaredCoupledIntent {
    static final String FILE="calcite-java-declared-survival-intent.bin";
    private static final int MAGIC=0x44435332,BREAK_MAGIC=0x44435333,PICKUP_MAGIC=0x44435334,TOOL_MAGIC=0x44435335,COBBLE_PICKUP_MAGIC=0x44435336,COBBLE_PLACE_MAGIC=0x44435337,FAMILY_MAGIC=0x44435338,MAX_FILE=32<<20,MAX_PLAYER=8<<20,MAX_CHUNK=255*4096;
    record Row(ChunkPos at,int timestamp,int afterTimestamp,byte[] before,int codec,byte[] after){
        Row{
            Objects.requireNonNull(at);before=before.clone();after=after.clone();
        }
        @Override public byte[] before(){return before.clone();}
        @Override public byte[] after(){return after.clone();}
        byte[] afterInline(){return ByteBuffer.allocate(after.length+5).putInt(after.length+1).put((byte)codec).put(after).array();}
    }
    record Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
            ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined,ItemEntityAnvil.CoupledPickup pickup,boolean nativeToolStats,boolean cobblePickup,boolean cobblePlacement,DeclaredStockHarvest family,calcite.game.PlayerBlockUse.Face placementFace){
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain){
            this(epoch,player,target,targetState,terrain,null,null,null,false,false,false,null,null);
        }
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
                ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined){this(epoch,player,target,targetState,terrain,drop,mined,null,false,false,false,null,null);}
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
                ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined,ItemEntityAnvil.CoupledPickup pickup){
            this(epoch,player,target,targetState,terrain,drop,mined,pickup,false,false,false,null,null);
        }
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
                ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined,ItemEntityAnvil.CoupledPickup pickup,boolean nativeToolStats){
            this(epoch,player,target,targetState,terrain,drop,mined,pickup,nativeToolStats,false,false,null,null);
        }
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
                ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined,ItemEntityAnvil.CoupledPickup pickup,
                boolean nativeToolStats,boolean cobblePickup){
            this(epoch,player,target,targetState,terrain,drop,mined,pickup,nativeToolStats,cobblePickup,false,null,null);
        }
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
                ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined,ItemEntityAnvil.CoupledPickup pickup,
                boolean nativeToolStats,boolean cobblePickup,boolean cobblePlacement){
            this(epoch,player,target,targetState,terrain,drop,mined,pickup,nativeToolStats,cobblePickup,cobblePlacement,null,null);
        }
        Receipt(byte[] epoch,PlayerSaveFiles.CoupledImages player,BlockPos target,int targetState,List<Row> terrain,
                ItemEntityAnvil.CoupledDrop drop,PlayerStatisticsFiles.CoupledMined mined,ItemEntityAnvil.CoupledPickup pickup,
                boolean nativeToolStats,boolean cobblePickup,boolean cobblePlacement,DeclaredStockHarvest family){
            this(epoch,player,target,targetState,terrain,drop,mined,pickup,nativeToolStats,cobblePickup,cobblePlacement,family,null);
        }
        Receipt{if((drop!=null||pickup!=null||cobblePlacement)!=(mined!=null)||drop!=null&&pickup!=null||pickup!=null&&!terrain.isEmpty()||
                nativeToolStats&&drop==null||cobblePickup&&pickup==null||cobblePlacement&&(drop!=null||pickup!=null||terrain.isEmpty())||
                family!=null&&((nativeToolStats?1:0)+(cobblePickup?1:0)+(cobblePlacement?1:0)!=1)||
                (placementFace!=null)!=(cobblePlacement&&family!=null&&family.oriented()))
                throw new IllegalArgumentException("incomplete coupled families");epoch=epoch.clone();Objects.requireNonNull(player);Objects.requireNonNull(target);terrain=List.copyOf(terrain);}
        @Override public byte[] epoch(){return epoch.clone();}
    }
    static boolean present(Path root){return !Files.notExists(root.resolve(FILE),NOFOLLOW_LINKS);}
    static void refusePending(Path root)throws IOException{
        if(present(root))throw new IOException("declared survival coupled intent requires explicit recovery");
    }
    private static byte[] digest(byte[] bytes){
        try{return MessageDigest.getInstance("SHA-256").digest(bytes);}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void put(DataOutputStream out,byte[] bytes,int limit,boolean nullable)throws IOException{
        if(bytes==null){if(!nullable)throw new IOException("missing coupled image");out.writeInt(-1);return;}
        if(bytes.length<1||bytes.length>limit)throw new IOException("coupled image outside bound");
        out.writeInt(bytes.length);out.write(bytes);
    }
    private static byte[] get(DataInputStream in,int limit,boolean nullable)throws IOException{
        int n=in.readInt();
        if(n==-1&&nullable)return null;
        if(n<1||n>limit||n>in.available())throw new IOException("invalid coupled image length");
        return in.readNBytes(n);
    }
    private static byte[] encode(Receipt receipt)throws IOException{
        if(receipt.terrain().isEmpty()!=(receipt.pickup()!=null)||receipt.terrain().size()>25)throw new IOException("invalid coupled terrain footprint");
        var raw=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(raw)){
            out.writeInt(receipt.family()!=null?FAMILY_MAGIC:receipt.cobblePlacement()?COBBLE_PLACE_MAGIC:receipt.cobblePickup()?COBBLE_PICKUP_MAGIC:receipt.nativeToolStats()?TOOL_MAGIC:receipt.pickup()!=null?PICKUP_MAGIC:receipt.drop()==null?MAGIC:BREAK_MAGIC);
            if(receipt.family()!=null){out.writeByte(receipt.family().code());out.writeByte(receipt.nativeToolStats()?1:receipt.cobblePickup()?2:receipt.placementFace()==null?3:4+receipt.placementFace().ordinal());}
            put(out,receipt.epoch(),512,false);
            var p=receipt.player();out.writeLong(p.player().getMostSignificantBits());out.writeLong(p.player().getLeastSignificantBits());
            put(out,p.primary(),MAX_PLAYER,false);put(out,p.previous(),MAX_PLAYER,true);put(out,p.next(),MAX_PLAYER,false);
            out.writeLong(p.modifiedSeconds());out.writeInt(p.modifiedNanos());
            var target=receipt.target();out.writeInt(target.x());out.writeInt(target.y());out.writeInt(target.z());out.writeInt(receipt.targetState());
            out.writeInt(receipt.terrain().size());var seen=new HashSet<ChunkPos>();
            for(var row:receipt.terrain()){
                if(!seen.add(row.at())||Math.abs((long)row.at().x())>1_875_000||Math.abs((long)row.at().z())>1_875_000)
                    throw new IOException("invalid coupled chunk position");
                out.writeInt(row.at().x());out.writeInt(row.at().z());out.writeInt(row.timestamp());out.writeInt(row.afterTimestamp());
                put(out,row.before(),MAX_CHUNK,false);out.writeByte(row.codec());put(out,row.after(),MAX_CHUNK,false);
                if(raw.size()>MAX_FILE-32)throw new IOException("coupled intent exceeds bound");
            }
            if(receipt.drop()!=null){
                var d=receipt.drop();out.writeInt(d.at().x());out.writeInt(d.at().z());out.writeInt(d.beforeStamp());out.writeInt(d.afterStamp());
                put(out,d.before(),MAX_CHUNK,receipt.family()!=null);put(out,d.after(),MAX_CHUNK,false);
                put(out,receipt.mined().before(),1<<20,false);put(out,receipt.mined().after(),1<<20,false);
            }else if(receipt.pickup()!=null){
                var d=receipt.pickup();out.writeInt(d.at().x());out.writeInt(d.at().z());out.writeInt(d.beforeStamp());out.writeInt(d.afterStamp());
                put(out,d.before(),MAX_CHUNK,false);put(out,d.live(),MAX_CHUNK,false);
                out.writeDouble(d.x());out.writeDouble(d.y());out.writeDouble(d.z());
                put(out,receipt.mined().before(),1<<20,false);put(out,receipt.mined().after(),1<<20,false);
            }else if(receipt.cobblePlacement()){
                put(out,receipt.mined().before(),1<<20,false);put(out,receipt.mined().after(),1<<20,false);
            }
        }
        byte[] payload=raw.toByteArray();if(payload.length>MAX_FILE-32)throw new IOException("coupled intent exceeds bound");
        raw.write(digest(payload));return raw.toByteArray();
    }
    private static Receipt decode(byte[] raw)throws IOException{
        if(raw.length<=32||raw.length>MAX_FILE)throw new IOException("coupled receipt outside bound");
        var payload=Arrays.copyOf(raw,raw.length-32);
        if(!Arrays.equals(digest(payload),Arrays.copyOfRange(raw,raw.length-32,raw.length)))throw new IOException("coupled checksum differs");
        try(var in=new DataInputStream(new ByteArrayInputStream(payload))){
            int magic=in.readInt();DeclaredStockHarvest family=null;calcite.game.PlayerBlockUse.Face placementFace=null;
            if(magic==FAMILY_MAGIC){
                family=DeclaredStockHarvest.decode(in.readUnsignedByte());
                int operation=in.readUnsignedByte();
                if(operation>=4&&operation<=9){
                    if(!family.oriented())throw new IOException("face variant on fixed stock family");
                    placementFace=calcite.game.PlayerBlockUse.Face.values()[operation-4];magic=COBBLE_PLACE_MAGIC;
                }else{
                    magic=switch(operation){
                        case 1->TOOL_MAGIC;case 2->COBBLE_PICKUP_MAGIC;case 3->COBBLE_PLACE_MAGIC;
                        default->throw new IOException("unknown typed harvest operation");
                    };
                    if(magic==COBBLE_PLACE_MAGIC&&family.oriented())throw new IOException("oriented stock placement lacks clicked face");
                }
            }
            if(magic!=MAGIC&&magic!=BREAK_MAGIC&&magic!=PICKUP_MAGIC&&magic!=TOOL_MAGIC&&magic!=COBBLE_PICKUP_MAGIC&&magic!=COBBLE_PLACE_MAGIC)throw new IOException("coupled receipt version differs");
            var epoch=get(in,512,false);var uuid=new UUID(in.readLong(),in.readLong());
            var player=new PlayerSaveFiles.CoupledImages(uuid,get(in,MAX_PLAYER,false),get(in,MAX_PLAYER,true),get(in,MAX_PLAYER,false),in.readLong(),in.readInt());
            var target=new BlockPos(in.readInt(),in.readInt(),in.readInt());int targetState=in.readInt();
            int n=in.readInt();if(n<0||n>25||(n==0)!=(magic==PICKUP_MAGIC||magic==COBBLE_PICKUP_MAGIC))throw new IOException("coupled receipt terrain count");
            var rows=new ArrayList<Row>();var seen=new HashSet<ChunkPos>();
            for(int i=0;i<n;i++){
                var at=new ChunkPos(in.readInt(),in.readInt());int stamp=in.readInt(),afterStamp=in.readInt();
                if(!seen.add(at)||Math.abs((long)at.x())>1_875_000||Math.abs((long)at.z())>1_875_000)
                    throw new IOException("invalid coupled chunk position");
                var before=get(in,MAX_CHUNK,false);int codec=in.readUnsignedByte();AnvilCompression.fromId(codec);
                rows.add(new Row(at,stamp,afterStamp,before,codec,get(in,MAX_CHUNK,false)));
            }
            ItemEntityAnvil.CoupledDrop drop=null;PlayerStatisticsFiles.CoupledMined mined=null;ItemEntityAnvil.CoupledPickup pickup=null;
            if(magic==BREAK_MAGIC||magic==TOOL_MAGIC){
                var at=new ChunkPos(in.readInt(),in.readInt());
                drop=new ItemEntityAnvil.CoupledDrop(at,in.readInt(),in.readInt(),get(in,MAX_CHUNK,family!=null),get(in,MAX_CHUNK,false));
                mined=new PlayerStatisticsFiles.CoupledMined(get(in,1<<20,false),get(in,1<<20,false));
            }else if(magic==PICKUP_MAGIC||magic==COBBLE_PICKUP_MAGIC){
                var at=new ChunkPos(in.readInt(),in.readInt());
                pickup=new ItemEntityAnvil.CoupledPickup(at,in.readInt(),in.readInt(),get(in,MAX_CHUNK,false),get(in,MAX_CHUNK,false),
                        in.readDouble(),in.readDouble(),in.readDouble());
                mined=new PlayerStatisticsFiles.CoupledMined(get(in,1<<20,false),get(in,1<<20,false));
            }
            if(magic==COBBLE_PLACE_MAGIC)mined=new PlayerStatisticsFiles.CoupledMined(get(in,1<<20,false),get(in,1<<20,false));
            if(in.available()!=0)throw new IOException("trailing coupled receipt bytes");
            return new Receipt(epoch,player,target,targetState,rows,drop,mined,pickup,magic==TOOL_MAGIC,magic==COBBLE_PICKUP_MAGIC,magic==COBBLE_PLACE_MAGIC,family,placementFace);
        }
    }
    private static byte[] read(Path root)throws IOException{
        var file=root.resolve(FILE);
        if(!Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())throw new IOException("coupled intent not a regular file");
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){
            var bytes=in.readNBytes(MAX_FILE+1);
            if(bytes.length>MAX_FILE)throw new IOException("coupled intent exceeds bound");
            return bytes;
        }
    }
    static int stage(Path root,Receipt receipt)throws IOException{
        refusePending(root);byte[] bytes=encode(receipt);
        var tmp=Files.createTempFile(root,".calcite-declared-survival-",".tmp");
        try{
            try(var out=FileChannel.open(tmp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                var pending=ByteBuffer.wrap(bytes);while(pending.hasRemaining())out.write(pending);out.force(true);
            }
            refusePending(root);Files.move(tmp,root.resolve(FILE),StandardCopyOption.ATOMIC_MOVE);
            RescueFilesystem.syncDirectory(root);
            if(!Arrays.equals(bytes,read(root)))throw new IOException("coupled durable readback differs");
            return bytes.length;
        }finally{Files.deleteIfExists(tmp);}
    }
    static Receipt inspect(Path root)throws IOException{return decode(read(root));}
    static void verifyStaged(Path root,Receipt receipt)throws IOException{
        if(!Arrays.equals(encode(receipt),read(root)))throw new IOException("coupled active intent changed");
    }
    private enum TerrainPhase { BEFORE,AFTER }
    enum Cut { AFTER_TERRAIN,AFTER_ENTITY,AFTER_PLAYER,AFTER_STATISTICS }
    @FunctionalInterface interface RecoveryWitness {void observe(Cut cut)throws IOException;}
    private static TerrainPhase phase(AnvilRegionFile file,Row row)throws IOException{
        var raw=file.readInlineRecord(row.at()).orElseThrow(()->new IOException("coupled terrain record missing"));
        int stamp=file.timestamp(row.at());
        if(stamp==row.afterTimestamp()&&Arrays.equals(raw,row.afterInline()))return TerrainPhase.AFTER;
        if(stamp==row.timestamp()&&Arrays.equals(raw,row.before()))return TerrainPhase.BEFORE;
        throw new IOException("coupled terrain image is neither exact before nor after: "+row.at());
    }
    /** Exact native storage order: preflight ALL known images before a
     * publication, commit remaining physical terrain, then ordinary
     * player backup/primary, verify every readback, retire durable intent. */
    static void rollForward(Path root,Path region,Path playerFolder,byte[] epoch,
            calcite.plugin.CalciteV1Registry.BlockSnapshot snapshot,int defaultMode,
            RecoveryWitness witness)throws IOException{
        byte[] raw=read(root);var receipt=decode(raw);
        if(!Arrays.equals(epoch,receipt.epoch()))throw new IOException("coupled receipt belongs to another declared epoch");
        var readers=PlayerSaveFiles.readOnly(playerFolder);
        boolean breaking=receipt.drop()!=null,picking=receipt.pickup()!=null,entityChange=breaking||picking,statChange=entityChange||receipt.cobblePlacement();
        ItemEntityAnvil entities=null;PlayerStatisticsFiles statistics=null;
        ItemEntityAnvil.DropPhase entityPhase=null;PlayerStatisticsFiles.MinedPhase minedPhase=null;
        if(entityChange){
            if(picking){
                String item=ItemEntityAnvil.validateCoupledPickup(receipt.pickup());
                if(!item.equals(receipt.family()!=null?receipt.family().item():receipt.cobblePickup()?"minecraft:cobblestone":"minecraft:dirt"))
                    throw new IOException("coupled pickup item differs from exact receipt family");
                readers.validateCoupledHarvestPickup(receipt.player(),defaultMode,item);
                if(receipt.family()!=null)PlayerStatisticsFiles.validateCoupledHarvestItem(receipt.player().player(),receipt.mined(),receipt.family(),false);
                else PlayerStatisticsFiles.validateCoupledPickedHarvest(receipt.player().player(),receipt.mined(),item);
            }else{
            String block=readers.validateCoupledHarvest(receipt.player(),defaultMode);
            if(receipt.family()!=null){
                if(!block.equals("minecraft:stone"))throw new IOException("typed tool harvest lacks exact wooden pickaxe");
                block=receipt.family().source();
            }
            DeclaredBlockStorage.validateCoupledTerrain(receipt,snapshot,block);
            ItemEntityAnvil.validateCoupledDrop(receipt.drop(),receipt.target(),receipt.family()!=null?receipt.family().item():block.equals("minecraft:stone")?"minecraft:cobblestone":"minecraft:dirt");
            boolean broken=readers.coupledHarvestBreaksTool(receipt.player());
            if(receipt.nativeToolStats()){
                if(receipt.family()!=null)PlayerStatisticsFiles.validateCoupledHarvestMine(receipt.player().player(),receipt.mined(),broken,receipt.family());
                else{
                    if(!block.equals("minecraft:stone"))throw new IOException("coupled tool statistics require stone harvest");
                    PlayerStatisticsFiles.validateCoupledWoodPickaxeMine(receipt.player().player(),receipt.mined(),broken);
                }
            }else{
                if(broken)throw new IOException("legacy coupled harvest cannot retire a tool");
                PlayerStatisticsFiles.validateCoupledHarvest(receipt.player().player(),receipt.mined(),block);
            }
            }
            var entityFolder=region.getParent().resolve("entities");
            if(!Files.isDirectory(entityFolder,NOFOLLOW_LINKS))throw new IOException("coupled entity folder missing");
            entities=new ItemEntityAnvil(entityFolder);statistics=new PlayerStatisticsFiles(root);
            entityPhase=picking?entities.pickupPhase(receipt.pickup()):entities.coupledPhase(receipt.drop());
            minedPhase=statistics.coupledMinedPhase(receipt.player().player(),receipt.mined());
        }else if(receipt.cobblePlacement()){
            if(receipt.family()!=null){
                readers.validateRecoveredHarvestPlacement(receipt.player(),defaultMode,receipt.family());
                DeclaredBlockStorage.validateCoupledTerrain(receipt,snapshot,receipt.family().item());
                PlayerStatisticsFiles.validateCoupledHarvestItem(receipt.player().player(),receipt.mined(),receipt.family(),true);
            }else{
                readers.validateRecoveredCobblePlacement(receipt.player(),defaultMode);
                DeclaredBlockStorage.validateCoupledTerrain(receipt,snapshot,"minecraft:cobblestone");
                PlayerStatisticsFiles.validateCoupledUsedCobble(receipt.player().player(),receipt.mined());
            }
            statistics=new PlayerStatisticsFiles(root);
            minedPhase=statistics.coupledMinedPhase(receipt.player().player(),receipt.mined());
        }else DeclaredBlockStorage.validateCoupledTerrain(receipt,snapshot,readers.validateCoupledConsumption(receipt.player(),defaultMode));
        var phases=new LinkedHashMap<ChunkPos,TerrainPhase>();
        for(var row:receipt.terrain())try(var file=AnvilRegionFile.openReadOnly(region,row.at().regionX(),row.at().regionZ())){
            phases.put(row.at(),phase(file,row));
        }
        var playerPhase=readers.coupledPhase(receipt.player());
        if(playerPhase!=PlayerSaveFiles.CoupledPhase.BEFORE&&phases.containsValue(TerrainPhase.BEFORE))
            throw new IOException("coupled player published before terrain completed");
        if(entityChange&&(entityPhase==ItemEntityAnvil.DropPhase.AFTER&&phases.containsValue(TerrainPhase.BEFORE)||
                playerPhase!=PlayerSaveFiles.CoupledPhase.BEFORE&&entityPhase!=ItemEntityAnvil.DropPhase.AFTER)||
                statChange&&minedPhase==PlayerStatisticsFiles.MinedPhase.AFTER&&playerPhase!=PlayerSaveFiles.CoupledPhase.AFTER)
            throw new IOException("coupled break families published out of order");
        if(!Arrays.equals(raw,read(root)))throw new IOException("coupled intent changed before recovery publication");
        if(entityChange){
            if(picking)entities.preflightCoupledPickup(receipt.pickup());else entities.preflightCoupledDrop(receipt.drop());
        }
        if(statChange)statistics.preflightCoupledMined(receipt.player().player(),receipt.mined());
        // Every target checked read-only above; exact same native inline
        // preflight for each actual still-before physical owned slot.
        for(var row:receipt.terrain())if(phases.get(row.at())==TerrainPhase.BEFORE)
            try(var file=AnvilRegionFile.openExistingDurable(region,row.at().regionX(),row.at().regionZ())){
                if(phase(file,row)!=TerrainPhase.BEFORE)throw new IOException("coupled terrain changed during preflight");
                file.checkEncodedReplacePreflight(row.at(),row.after().length,AnvilCompression.fromId(row.codec()));
            }
        // Never write on an unexpected player/terrain cut discovered before
        // publication; the journal remains a durable fence thereafter.
        if(readers.coupledPhase(receipt.player())!=playerPhase||entityChange&&
                (picking?entities.pickupPhase(receipt.pickup()):entities.coupledPhase(receipt.drop()))!=entityPhase||
                statChange&&statistics.coupledMinedPhase(receipt.player().player(),receipt.mined())!=minedPhase)
            throw new IOException("coupled player/entity/statistics phase changed");
        for(var row:receipt.terrain()){
            try(var file=AnvilRegionFile.openExistingDurable(region,row.at().regionX(),row.at().regionZ())){
                if(phase(file,row)!=phases.get(row.at()))throw new IOException("coupled terrain changed before replay");
                if(phases.get(row.at())==TerrainPhase.BEFORE){
                    file.writePreflightCompressed(row.at(),row.after(),AnvilCompression.fromId(row.codec()),row.afterTimestamp());file.force();
                }
                if(phase(file,row)!=TerrainPhase.AFTER)throw new IOException("coupled terrain replay readback differs");
            }
        }
        if(!picking)witness.observe(Cut.AFTER_TERRAIN);
        if(entityChange){
            if(picking)entities.rollForwardCoupledPickup(receipt.pickup(),entityPhase);else entities.rollForwardCoupledDrop(receipt.drop(),entityPhase);
            witness.observe(Cut.AFTER_ENTITY);
        }
        if(readers.coupledPhase(receipt.player())!=playerPhase)throw new IOException("coupled player changed before replay");
        new PlayerSaveFiles(playerFolder,java.time.Clock.systemUTC()).rollForwardCoupled(receipt.player());
        witness.observe(Cut.AFTER_PLAYER);
        if(statChange){
            statistics.rollForwardCoupledMined(receipt.player().player(),receipt.mined(),minedPhase);
            witness.observe(Cut.AFTER_STATISTICS);
            if(entityChange&&(picking?entities.pickupPhase(receipt.pickup()):entities.coupledPhase(receipt.drop()))!=ItemEntityAnvil.DropPhase.AFTER||
                    statistics.coupledMinedPhase(receipt.player().player(),receipt.mined())!=PlayerStatisticsFiles.MinedPhase.AFTER)
                throw new IOException("coupled break entity/statistics readback differs");
        }
        if(readers.coupledPhase(receipt.player())!=PlayerSaveFiles.CoupledPhase.AFTER)throw new IOException("coupled player replay incomplete");
        for(var row:receipt.terrain())try(var file=AnvilRegionFile.openReadOnly(region,row.at().regionX(),row.at().regionZ())){
            if(phase(file,row)!=TerrainPhase.AFTER)throw new IOException("coupled terrain changed after replay");
        }
        if(!Arrays.equals(raw,read(root)))throw new IOException("coupled intent changed before retirement");
        Files.delete(root.resolve(FILE));RescueFilesystem.syncDirectory(root);
    }
    static void abortUnpublished(Path root,Path region,Path playerFolder,byte[] exactEpoch)throws IOException{
        byte[] bytes=read(root);var receipt=decode(bytes);
        if(!Arrays.equals(exactEpoch,receipt.epoch()))throw new IOException("coupled receipt belongs to another declared epoch");
        PlayerSaveFiles.readOnly(playerFolder).verifyUnpublishedCoupled(receipt.player());
        if(receipt.drop()!=null||receipt.pickup()!=null){
            var entities=new ItemEntityAnvil(region.getParent().resolve("entities"));var stats=new PlayerStatisticsFiles(root);
            if((receipt.pickup()!=null?entities.pickupPhase(receipt.pickup()):entities.coupledPhase(receipt.drop()))!=ItemEntityAnvil.DropPhase.BEFORE||
                    stats.coupledMinedPhase(receipt.player().player(),receipt.mined())!=PlayerStatisticsFiles.MinedPhase.BEFORE)
                throw new IOException("coupled break entity/statistics already published");
        }
        if(receipt.cobblePlacement()&&new PlayerStatisticsFiles(root).coupledMinedPhase(receipt.player().player(),receipt.mined())!=PlayerStatisticsFiles.MinedPhase.BEFORE)
            throw new IOException("coupled cobble placement statistic already published");
        for(var row:receipt.terrain())
            try(var file=AnvilRegionFile.openReadOnly(region,row.at().regionX(),row.at().regionZ())){
                if(file.timestamp(row.at())!=row.timestamp()||
                        !Arrays.equals(file.readInlineRecord(row.at()).orElse(null),row.before()))
                    throw new IOException("coupled terrain before-image changed");
            }
        if(!Arrays.equals(bytes,read(root)))throw new IOException("coupled intent changed during recovery");
        Files.delete(root.resolve(FILE));RescueFilesystem.syncDirectory(root);
    }
}
