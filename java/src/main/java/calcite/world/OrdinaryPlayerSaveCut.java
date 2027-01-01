package calcite.world;

import calcite.runtime.PlayerProgressFiles;
import calcite.runtime.PlayerSaveFiles;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Exact current ordinary player's existing physical writer family.
 * Only the already-reserved ordinary owner can lend its source; the
 * scalar writer and the bounded named mixed save share this family. */
final class OrdinaryPlayerSaveCut {
    private final Path world;
    private final UUID id;
    private final PlayerSaveFiles writer;
    private final PlayerSaveFiles.PreparedCheckpoint primary;
    private final PlayerProgressFiles.PreparedSnapshot stats,advancements;
    private final StockWorldRescue journal;
    private final long tick;
    private final List<RescueJournalFrames.Record> records;
    private boolean issued;

    private OrdinaryPlayerSaveCut(Path world,UUID id,PlayerSaveFiles writer,PlayerSaveFiles.PreparedCheckpoint primary,
            PlayerProgressFiles.PreparedSnapshot stats,PlayerProgressFiles.PreparedSnapshot advancements,
            long tick,StockWorldRescue journal)throws IOException{
        this.world=world.toAbsolutePath().normalize();this.id=id;this.writer=writer;this.primary=primary;this.stats=stats;this.advancements=advancements;
        this.tick=tick;this.journal=journal;
        if(!primary.belongsTo(this.world.resolve("players/data"),id)||stats!=null&&!stats.targetIs(world.resolve("players/stats/"+id+".json"))
                ||advancements!=null&&!advancements.targetIs(world.resolve("players/advancements/"+id+".json")))
            throw new IOException("ordinary player save targets belong to another family");
        var rows=new ArrayList<RescueJournalFrames.Record>(3);
        if(journal!=null){
            rows.add(new RescueJournalFrames.Record(1,tick,"players/data/"+id+".dat",primary.bytes()));
            var s=stats==null?null:stats.changedBytes();
            var a=advancements==null?null:advancements.changedBytes();
            if(s!=null)rows.add(new RescueJournalFrames.Record(1,tick,"players/stats/"+id+".json",s));
            if(a!=null)rows.add(new RescueJournalFrames.Record(1,tick,"players/advancements/"+id+".json",a));
        }
        records=List.copyOf(rows);
    }
    static OrdinaryPlayerSaveCut capture(Path world,UUID id,PlayerSaveFiles writer,PlayerSaveFiles.CheckpointSource before,
            CompoundTag snapshot,PlayerProgressFiles.PreparedSnapshot stats,PlayerProgressFiles.PreparedSnapshot advancements,
            long tick,StockWorldRescue journal,boolean firstDeparture)throws IOException{
        writer.verifyCheckpoint(before);
        var primary=firstDeparture?PlayerSaveFiles.prepareDepartureCheckpoint(before,snapshot):
                PlayerSaveFiles.prepareCheckpoint(before,snapshot);
        var cut=new OrdinaryPlayerSaveCut(world,id,writer,primary,stats,advancements,tick,journal);
        cut.verifyProgress();return cut;
    }

    /** Immutable exact native ordered rows; capture alone cannot append. */
    List<RescueJournalFrames.Record> records(){return records;}

    /** This witness exists only during the real physical primary stage,
     * after the writer has rechecked both before-images. */
    static final class JournalReady {
        private final OrdinaryPlayerSaveCut cut;
        private boolean issued;
        private final PreparedMixed mixed;
        private JournalReady(OrdinaryPlayerSaveCut cut){this(cut,null);}
        private JournalReady(OrdinaryPlayerSaveCut cut,PreparedMixed mixed){this.cut=cut;this.mixed=mixed;}
        List<RescueJournalFrames.Record> previewMixed(StockWorldRescue journal,Path world,long tick)throws IOException{
            if(issued||mixed==null||cut.journal!=journal||!cut.world.equals(world.toAbsolutePath().normalize())||
                    cut.tick!=tick||cut.records.isEmpty())throw new IOException("foreign mixed player physical witness");
            mixed.verify();return cut.records;
        }
        long tick(){return cut.tick;}
        List<RescueJournalFrames.Record> claim(StockWorldRescue journal,Path world)throws IOException{
            if(issued||cut.journal!=journal||!cut.world.equals(world.toAbsolutePath().normalize())||cut.records.isEmpty())
                throw new IOException("foreign or issued ordinary player journal cut");
            issued=true;return cut.records;
        }
    }
    static final class Receipt {
        private final OrdinaryPlayerSaveCut cut;
        private final PlayerSaveFiles.CheckpointSource next;
        private final JournalReady ready;
        private final StockWorldRescue.OrdinaryPlayerReceipt durable;
        private boolean accepted;
        private Receipt(OrdinaryPlayerSaveCut cut,PlayerSaveFiles.CheckpointSource next,JournalReady ready,
                        StockWorldRescue.OrdinaryPlayerReceipt durable){
            this.cut=cut;this.next=next;this.ready=ready;this.durable=durable;
        }
        PlayerSaveFiles.CheckpointSource accept(OrdinaryPlayerSaveCut expected)throws IOException{
            if(accepted||cut!=expected)
                throw new IOException("foreign or already accepted ordinary player physical receipt");
            if(cut.journal!=null){
                if(durable==null||ready==null)throw new IOException("ordinary player receipt lacks durable journal");
                durable.require(ready);
            }
            accepted=true;return next;
        }
    }
    private void verifyProgress()throws IOException{
        if(stats!=null)stats.verify();
        if(advancements!=null)advancements.verify();
    }
    private record ProgressSource(WorldTimeFiles.Image image,List<StockPoiPeriodicCut.Identity> parents,StockMapCheckpointCut.Identity identity){
        static ProgressSource capture(Path world,Path target)throws IOException{
            var parents=StockPoiPeriodicCut.parents(world,target.getParent());
            if(parents==null)throw new IOException("mixed progress parents unavailable");
            var image=WorldTimeFiles.Image.capture(target);
            StockMapCheckpointCut.Identity identity=image.bytes()==null?null:StockMapCheckpointCut.Identity.file(target);
            if(image.bytes()!=null&&identity==null)throw new IOException("mixed progress source unavailable");
            var cut=new ProgressSource(image,parents,identity);cut.verify();return cut;
        }
        void verify()throws IOException{
            for(var parent:parents)parent.verify();
            if(identity!=null){
                if(StockMapCheckpointCut.Identity.file(image.path())==null)throw new IOException("mixed progress source aliased");
                if(!identity.equals(StockMapCheckpointCut.Identity.file(image.path())))throw new IOException("mixed progress inode changed");
            }else if(!java.nio.file.Files.notExists(image.path(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("mixed progress source appeared");
            image.verify();
        }
    }
    final class PreparedMixed implements AutoCloseable{
        private final PlayerSaveFiles.HeldCheckpoint held;
        private final ProgressSource statSource,advSource;
        private final JournalReady ready;
        private boolean used;
        PreparedMixed(PlayerSaveFiles.HeldCheckpoint held,ProgressSource statSource,ProgressSource advSource){
            this.held=held;this.statSource=statSource;this.advSource=advSource;ready=new JournalReady(OrdinaryPlayerSaveCut.this,this);
        }
        JournalReady ready(){return ready;}
        void verify()throws IOException{
            if(used||issued)throw new IOException("mixed player already issued");
            held.verify();verifyProgress();if(statSource!=null)statSource.verify();if(advSource!=null)advSource.verify();
        }
        Receipt publish(StockWorldRescue.OrdinaryPlayerReceipt durable,PlayerSaveFiles.CheckpointBegin afterPrimary)throws IOException{
            verify();durable.require(ready);used=true;issued=true;
            var next=held.publish(()->{
                verifyProgress();if(statSource!=null)statSource.verify();if(advSource!=null)advSource.verify();
                durable.require(ready);
            });
            afterPrimary.begin();
            if(stats!=null){statSource.verify();stats.publish(bytes->{});}
            if(advancements!=null){advSource.verify();advancements.publish(bytes->{});}
            writer.verifyCheckpoint(next);
            if(stats!=null)stats.verifyPublished();
            if(advancements!=null)advancements.verifyPublished();
            held.close();
            return new Receipt(OrdinaryPlayerSaveCut.this,next,ready,durable);
        }
        @Override public void close()throws IOException{held.close();}
    }
    PreparedMixed prepareMixed()throws IOException{
        if(issued||journal==null)throw new IOException("mixed player cut unavailable");
        var stat=stats==null?null:ProgressSource.capture(world,world.resolve("players/stats/"+id+".json"));
        var adv=advancements==null?null:ProgressSource.capture(world,world.resolve("players/advancements/"+id+".json"));
        var held=writer.holdCheckpoint(primary);boolean retained=false;
        try{var cut=new PreparedMixed(held,stat,adv);cut.verify();retained=true;return cut;}
        finally{if(!retained)held.close();}
    }

    Receipt publish(Runnable beginWrite)throws IOException{
        Objects.requireNonNull(beginWrite);
        if(issued)throw new IOException("ordinary player physical cut already issued");
        issued=true;
        // The exact progress physical source must still match immediately
        // before the primary pair begins, not merely at the earlier capture.
        verifyProgress();
        var ready=new JournalReady[1];
        var durable=new StockWorldRescue.OrdinaryPlayerReceipt[1];
        var next=writer.publishCheckpoint(primary,()->{
            verifyProgress();
            if(journal!=null){
                ready[0]=new JournalReady(this);
                durable[0]=journal.appendOrdinaryPlayer(ready[0]);
                durable[0].require(ready[0]);
            }
            beginWrite.run();
        });
        // Native physical order: primary pair, then changed statistics,
        // then changed advancements. The primary baseline advances only
        // after the real physical result of the entire selected family.
        if(stats!=null)stats.publish(bytes->{});
        if(advancements!=null)advancements.publish(bytes->{});
        writer.verifyCheckpoint(next);
        if(stats!=null)stats.verifyPublished();
        if(advancements!=null)advancements.verifyPublished();
        return new Receipt(this,next,ready[0],durable[0]);
    }
}
