package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.StockFarmSpawn;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.function.IntSupplier;
import java.util.function.ToLongFunction;
import java.util.random.RandomGenerator;

/** Natural spawning for the species owned by the live resident entity simulation. */
final class LiveNaturalSpawning {
    private final LiveItemEntities.World world;
    private final LiveResidentMobs mobs;
    private final StockSpawnSettings settings;
    private StockNaturalAudit audit;
    void audit(StockNaturalAudit audit){if(this.audit!=null)throw new IllegalStateException("natural audit already bound");this.audit=Objects.requireNonNull(audit);}
    private Predicate<LiveItemEntities.NaturalSpawn> gate=ignored->true;
    private IntSupplier skyDarkening;
    private java.util.function.BooleanSupplier spawnMobs=()->true,spawnMonsters=()->true;
    private java.util.function.IntFunction<java.util.function.Function<BlockPos,Optional<calcite.game.LocalDifficulty>>> difficultySource=ignored->at->Optional.empty();
    private java.util.function.Function<BlockPos,Optional<calcite.game.LocalDifficulty>> phaseDifficulty;
    private Set<ChunkPos> phaseFullCut;
    private java.util.function.Function<Set<ChunkPos>,List<KeptStockSpawnCount>> keptLocal=ignored->List.of();
    void keptLocal(java.util.function.Function<Set<ChunkPos>,List<KeptStockSpawnCount>> source){
        keptLocal=Objects.requireNonNull(source);
    }
    void spawnDifficulty(java.util.function.IntFunction<java.util.function.Function<BlockPos,Optional<calcite.game.LocalDifficulty>>> source){
        difficultySource=Objects.requireNonNull(source);
    }

    private StockSpawnSettings.MonsterLight monsterLight;
    private java.util.function.BooleanSupplier thundering=()->false;
    private Predicate<BlockPos> border=ignored->true;
    private BlockPos respawn;
    private record Charge(BlockPos position,double amount) {}
    private final List<Charge> charges=new ArrayList<>();
    private RegionLayout.Snapshot regionCut;
    private int regionDimension;
    private java.util.concurrent.Executor regionWorkers=java.util.concurrent.ForkJoinPool.commonPool();
    void publishRegionCut(RegionLayout.Snapshot cut,int dimension,java.util.concurrent.Executor workers){
        regionCut=cut;regionDimension=dimension;regionWorkers=Objects.requireNonNull(workers);
    }

    LiveNaturalSpawning(LiveItemEntities.World world,LiveResidentMobs mobs,StockSpawnSettings settings){
        this.world=world;this.mobs=mobs;this.settings=settings;monsterLight=settings.monsterLight("minecraft:overworld");
    }
    void gate(Predicate<LiveItemEntities.NaturalSpawn> gate){this.gate=Objects.requireNonNull(gate);}
    void rules(java.util.function.BooleanSupplier mobs,java.util.function.BooleanSupplier monsters){
        spawnMobs=Objects.requireNonNull(mobs);spawnMonsters=Objects.requireNonNull(monsters);
    }
    void skyDarkening(IntSupplier source){skyDarkening=Objects.requireNonNull(source);}
    void spawnLight(String type,java.util.function.BooleanSupplier storm){
        monsterLight=settings.monsterLight(type);thundering=Objects.requireNonNull(storm);
    }
    int monsterDarkening(long time){
        return thundering.getAsBoolean()?10:levelDarkening(time);
    }
    private int levelDarkening(long time){
        return skyDarkening==null?skyDarken(time):skyDarkening.getAsInt();
    }
    void spawnArea(Predicate<BlockPos> border,BlockPos respawn){
        this.border=Objects.requireNonNull(border);this.respawn=respawn;
    }

    void tick(Set<ChunkPos> ticking,long time,int difficulty,LiveExperienceOrbs.Activate activate,
              ToLongFunction<String> untouched)throws IOException{
        // Keep the legacy production RNG until the level's earlier chunk phase
        // and native candidate/shuffle ownership are ported together.
        tick(ticking,time,difficulty,activate,untouched,ThreadLocalRandom.current());
    }

    private record Eligible(String category,int cap,int[] local) {
        int id(){return category.equals("monster")?SpawnLocalCaps.MONSTER:SpawnLocalCaps.CREATURE;}
    }

    /** Legacy caller while the exact candidate owner and earlier level phase are separate. */
    void tick(Set<ChunkPos> ticking,long time,int difficulty,LiveExperienceOrbs.Activate activate,
              ToLongFunction<String> untouched,RandomGenerator random)throws IOException{
        tick(ticking,time,difficulty,activate,untouched,random,null);
    }
    private void tick(Set<ChunkPos> ticking,long time,int difficulty,LiveExperienceOrbs.Activate activate,
              ToLongFunction<String> untouched,RandomGenerator random,Set<ChunkPos> fullCut)throws IOException{
        Objects.requireNonNull(random);
        var players=mobs.playerPositions();
        if(!spawnMobs.getAsBoolean()||players.isEmpty()||ticking.isEmpty())return;
        var playerIndex=new SpawnPlayerIndex(players);
        var tracked=playerIndex.tracked();
        var chunks=new ArrayList<ChunkPos>();
        for(var chunk:ticking){
            if(!tracked.contains(chunk)||!world.available(chunk)||!wholeChunkInsideBorder(chunk))continue;
            if(playerIndex.nearChunk(chunk))chunks.add(chunk);
        }
        tickChunkOrder(tracked.size(),chunks,ticking,time,difficulty,activate,untouched,
                random,players.size(),playerIndex,true,false,null,fullCut);
    }

    /** Ordered sendable candidates, already filtered by the authoritative
     * natural-spawn tracker and actual horizontal player proximity.
     * The list includes non-entity-ticking and outside-border candidates: the
     * native level shuffles every such candidate before its spawn eligibility
     * checks, even with natural spawning disabled. This is the ordinary
     * non-thunder consumer, not yet the complete level phase/stream binding. */
    void tickCandidates(int tracked,List<ChunkPos> ordered,Set<ChunkPos> ticking,long time,int difficulty,
                        LiveExperienceOrbs.Activate activate,ToLongFunction<String> untouched,RandomGenerator random)throws IOException{
        Objects.requireNonNull(ordered);Objects.requireNonNull(ticking);Objects.requireNonNull(random);
        if(tracked<0)throw new IllegalArgumentException("negative natural spawn tracker count");
        if(thundering.getAsBoolean())throw new IllegalStateException("ordinary spawn candidate phase does not own thunder draws");
        var players=mobs.playerPositions();
        // Never reconstruct or refilter the supplied ordered candidate list
        // from this entity owner's (possibly narrower) player observations.
        tickChunkOrder(tracked,new ArrayList<>(ordered),ticking,time,difficulty,activate,untouched,
                random,players.size(),new SpawnPlayerIndex(players),spawnMobs.getAsBoolean(),true);
    }

    @FunctionalInterface interface Inhabit{void tick(ChunkPos at)throws IOException;}

    /** Actual owner phase. Only a proven shuffle-only native scope borrows the level stream. */
    void tickOwnedCandidates(int tracked,List<ChunkPos> ordered,Set<ChunkPos> listed,Set<ChunkPos> active,long time,int difficulty,
            LiveExperienceOrbs.Activate activate,ToLongFunction<String> untouched,RandomGenerator levelRandom,Inhabit inhabit)throws IOException{
        tickOwnedCandidates(tracked,ordered,listed,active,time,difficulty,activate,untouched,levelRandom,inhabit,null);
    }
    void tickOwnedCandidates(int tracked,List<ChunkPos> ordered,Set<ChunkPos> listed,Set<ChunkPos> active,long time,int difficulty,
            LiveExperienceOrbs.Activate activate,ToLongFunction<String> untouched,RandomGenerator levelRandom,
            Inhabit inhabit,Set<ChunkPos> fullCut)throws IOException{
        Objects.requireNonNull(ordered);Objects.requireNonNull(listed);Objects.requireNonNull(active);Objects.requireNonNull(levelRandom);Objects.requireNonNull(inhabit);
        if(tracked<0)throw new IllegalArgumentException("negative natural spawn tracker count");
        if(phaseDifficulty!=null)throw new IllegalStateException("nested natural difficulty phase");
        phaseDifficulty=Objects.requireNonNull(difficultySource.apply(difficulty));
        phaseFullCut=fullCut;
        try{
            // Native thunder interleaves strike and per-chunk spawning draws.
            boolean storm=thundering.getAsBoolean();
            boolean shuffleOnly=!storm&&(!spawnMobs.getAsBoolean()||ordered.stream().noneMatch(listed::contains));
            if(audit!=null)audit.begin(time,storm?StockNaturalAudit.Route.THUNDER_LEGACY:
                    shuffleOnly?StockNaturalAudit.Route.LEVEL_SHUFFLE:StockNaturalAudit.Route.LEGACY_SPAWNS,
                    tracked,difficulty,ordered,listed,active);
            if(storm){
                for(var at:ordered)inhabit.tick(at);
                tick(active,time,difficulty,activate,untouched,audit==null?ThreadLocalRandom.current():audit.legacy(ThreadLocalRandom.current()),fullCut);
            }else if(shuffleOnly){
                var shuffled=new ArrayList<>(ordered);shuffle(shuffled,levelRandom);for(var at:shuffled)inhabit.tick(at);
            }else{
                // Unported category/cap/constructor draws must not consume the authoritative stream.
                var players=mobs.playerPositions();
                tickChunkOrder(tracked,new ArrayList<>(ordered),listed,time,difficulty,activate,untouched,
                        audit==null?ThreadLocalRandom.current():audit.legacy(ThreadLocalRandom.current()),players.size(),
                        new SpawnPlayerIndex(players),true,true,inhabit,fullCut);
            }
            if(audit!=null)audit.end();
        }finally{phaseDifficulty=null;phaseFullCut=null;}
    }

    private static void shuffle(List<ChunkPos> chunks,RandomGenerator random){
        for(int i=chunks.size();i>1;i--)Collections.swap(chunks,i-1,random.nextInt(i));
    }

    private boolean wholeChunkInsideBorder(ChunkPos chunk){
        int bx=chunk.x()*16,bz=chunk.z()*16;
        return border.test(new BlockPos(bx,0,bz))&&border.test(new BlockPos(bx+15,0,bz+15));
    }

    private void tickChunkOrder(int tracked,List<ChunkPos> chunks,Set<ChunkPos> ticking,long time,int difficulty,
                       LiveExperienceOrbs.Activate activate,ToLongFunction<String> untouched,RandomGenerator random,
                       int playerCount,SpawnPlayerIndex playerIndex,boolean enabled,boolean ownerOrdered)throws IOException{
        tickChunkOrder(tracked,chunks,ticking,time,difficulty,activate,untouched,random,playerCount,playerIndex,enabled,ownerOrdered,null,null);
    }
    private void tickChunkOrder(int tracked,List<ChunkPos> chunks,Set<ChunkPos> ticking,long time,int difficulty,
                       LiveExperienceOrbs.Activate activate,ToLongFunction<String> untouched,RandomGenerator random,
                       int playerCount,SpawnPlayerIndex playerIndex,boolean enabled,boolean ownerOrdered,Inhabit inhabit,Set<ChunkPos> fullCut)throws IOException{
        if(chunks.isEmpty())return;
        charges.clear();
        // ServerLevel.tickChunks filters globally once, before the shuffle.
        // NaturalSpawner.spawnForChunk then visits eligible categories for each
        // shuffled chunk, rechecking each relevant player's *local* cap after
        // earlier admissions. The global threshold is not a per-chunk stop.
        var eligible=new ArrayList<Eligible>();
        int darkening=0;
        if(enabled){
            darkening=levelDarkening(time);
            for(var resident:mobs.spawnDensity(fullCut)){
                var position=resident.position();
                var pos=new BlockPos((int)Math.floor(position.x()),(int)Math.floor(position.y()),(int)Math.floor(position.z()));
                var cost=world.biome(pos).map(biome->settings.cost(biome,resident.type())).orElse(null);
                if(cost!=null&&cost.charge()!=0)charges.add(new Charge(pos,cost.charge()));
            }
            // Only the published FULL cut proves the kept root's local
            // ownership. Legacy/null cuts retain the previous behavior.
            List<KeptStockSpawnCount> kept=null;
            for(var category:List.of("monster","creature")){
                if(category.equals("monster")&&(difficulty==0||!spawnMonsters.getAsBoolean())
                        ||category.equals("creature")&&time%400!=0)continue;
                int cap=category.equals("monster")?70:10;
                var population=mobs.population(category,settings,fullCut);
                long count=population.size()+untouched.applyAsLong(category);
                int limit=cap*tracked/289;
                if(count>=limit)continue;
                int[] local=new int[playerCount];
                for(var mob:population)
                    playerIndex.charge(local,ChunkPos.containing(mob.x(),mob.z()));
                // The kept entries already participate in untouched's
                // global count. Only add their missing local observation.
                if(kept==null)kept=fullCut==null?List.of():keptLocal.apply(fullCut);
                for(var root:kept)if(category.equals(settings.category(root.type())))
                    playerIndex.charge(local,root.column());
                eligible.add(new Eligible(category,cap,local));
            }
        }
        // Native random.source.shuffle: one descending bounded draw per swap.
        // No category, gamerule, border or entity-ticking check may remove an
        // authoritative ordered candidate before that draw.
        shuffle(chunks,random);
        if(eligible.isEmpty()){
            if(inhabit!=null)for(var chunk:chunks)inhabit.tick(chunk);
            return;
        }
        int[][] localCounts=new int[2][];int[] limits=new int[2];
        for(var category:eligible){localCounts[category.id()]=category.local();limits[category.id()]=category.cap();}
        var localCaps=new SpawnLocalCaps(playerIndex,localCounts,limits);
        // The native shuffled order, mutation, RNG and global caps remain on this thread.
        // Regions propose only immutable spatial membership before any chunk callbacks run.
        var proposals=!ownerOrdered||regionCut==null?null:
                RegionalSpawnProposals.capture(regionCut,regionDimension,chunks,playerIndex,regionWorkers);
        for(int index=0;index<chunks.size();index++){
            var chunk=chunks.get(index);
            if(inhabit!=null)inhabit.tick(chunk);
            if(ownerOrdered&&(!ticking.contains(chunk)||!world.available(chunk)||!wholeChunkInsideBorder(chunk)))continue;
            var span=proposals==null?null:proposals.matching(regionCut,regionDimension,playerIndex,index,chunk);
            int gen=-1,mask=0;
            for(var category:eligible){
                if(gen!=localCaps.generation()){
                    gen=localCaps.generation();mask=localCaps.mask(chunk,span);
                    if(mask==0)break;
                }
                if((mask&(1<<category.id()))!=0)
                    attempt(chunk,category.category(),playerIndex,ticking,darkening,difficulty,random,activate,category.local(),null,localCaps);
            }
        }
    }

    int attempt(ChunkPos chunk,String category,List<Vec3> players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        RandomGenerator random,LiveExperienceOrbs.Activate activate,int[] local)throws IOException{
        return attempt(chunk,category,new SpawnPlayerIndex(players),ticking,darkening,difficulty,random,activate,local);
    }

    int attemptRegional(RegionLayout.Snapshot layout,int dimension,ChunkPos chunk,String category,List<Vec3> players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        RandomGenerator random,LiveExperienceOrbs.Activate activate,int[] local,RegionalSpawnDraws.Slot draws)throws IOException{
        draws.requireScope(layout,dimension,layout.owner(dimension,chunk.x(),chunk.z()));
        return attempt(chunk,category,new SpawnPlayerIndex(players),ticking,darkening,difficulty,random,activate,local,Objects.requireNonNull(draws));
    }

    private int attempt(ChunkPos chunk,String category,SpawnPlayerIndex players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        RandomGenerator random,LiveExperienceOrbs.Activate activate,int[] local)throws IOException{
        return attempt(chunk,category,players,ticking,darkening,difficulty,random,activate,local,null);
    }

    private int attempt(ChunkPos chunk,String category,SpawnPlayerIndex players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        RandomGenerator random,LiveExperienceOrbs.Activate activate,int[] local,RegionalSpawnDraws.Slot draws)throws IOException{
        return attempt(chunk,category,players,ticking,darkening,difficulty,random,activate,local,draws,null);
    }

    private int attempt(ChunkPos chunk,String category,SpawnPlayerIndex players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        RandomGenerator random,LiveExperienceOrbs.Activate activate,int[] local,RegionalSpawnDraws.Slot draws,
                        SpawnLocalCaps localCaps)throws IOException{
        int x=chunk.x()*16+random.nextInt(16),z=chunk.z()*16+random.nextInt(16);
        var surface=world.surface(x,z);
        int min=world.minY();
        if(surface.isEmpty()||surface.getAsInt()<min)return 0;
        // getRandomPosWithin samples from the dimension floor through the surface.
        int y=min+random.nextInt(surface.getAsInt()-min+1);
        if(y<=min||!world.spawnOriginOpen(new BlockPos(x,y,z)))return 0;
        return attemptFrom(x,y,z,category,players,ticking,darkening,difficulty,random,activate,local,draws,localCaps);
    }

    /** Consume a worker origin only after the owning level revalidates its read loan and random stream.
     * Empty means stale: the caller may use the ordinary attempt with the original RNG unchanged. */
    OptionalInt attemptPlanned(SpawnOriginLoan loan,RegionLayout.Snapshot layout,SpawnOriginLoan.Plan plan,
                        String category,List<Vec3> players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        calcite.world.WorldgenRandom.Legacy random,LiveExperienceOrbs.Activate activate,int[] local)throws IOException{
        return attemptPlanned(loan,layout,plan,category,players,ticking,darkening,difficulty,random,activate,local,null);
    }

    OptionalInt attemptPlanned(SpawnOriginLoan loan,RegionLayout.Snapshot layout,SpawnOriginLoan.Plan plan,
                        String category,List<Vec3> players,Set<ChunkPos> ticking,int darkening,int difficulty,
                        calcite.world.WorldgenRandom.Legacy random,LiveExperienceOrbs.Activate activate,int[] local,RegionalSpawnDraws.Slot draws)throws IOException{
        if(draws!=null)draws.requireScope(layout,loan.dimension(),loan.actor());
        if(!ticking.contains(plan.column())||world.minY()!=plan.minY())return OptionalInt.empty();
        var at=plan.position();var surface=world.surface(at.x(),at.z());
        if(surface.isEmpty()||surface.getAsInt()!=plan.surface())return OptionalInt.empty();
        var origin=loan.accept(layout,plan,random);
        if(origin.isEmpty())return OptionalInt.empty();
        var p=origin.get();
        // The ordinary mutable world check is retained, including dynamic block entity/lid facts.
        if(p.y()<=plan.minY()||!world.spawnOriginOpen(p))return OptionalInt.of(0);
        return OptionalInt.of(attemptFrom(p.x(),p.y(),p.z(),category,new SpawnPlayerIndex(players),ticking,darkening,difficulty,random,activate,local,draws,null));
    }

    private int attemptFrom(int x,int y,int z,String category,SpawnPlayerIndex players,Set<ChunkPos> ticking,
                        int darkening,int difficulty,RandomGenerator random,LiveExperienceOrbs.Activate activate,int[] local,RegionalSpawnDraws.Slot draws,
                        SpawnLocalCaps localCaps)throws IOException{
        int made=0;
        var origin=new ChunkPos(x>>4,z>>4);
        for(int pack=0;pack<3;pack++){
            int px=x,pz=z,steps=(int)Math.ceil(random.nextFloat()*4);
            int groupSize=0;Boolean packBaby=null;
            StockSpawnSettings.Entry selected=null;
            LiveResidentMobs.Type type=null;
            for(int step=0;step<steps;step++){
                px+=random.nextInt(6)-random.nextInt(6);
                pz+=random.nextInt(6)-random.nextInt(6);
                var pos=new BlockPos(px,y,pz);
                var at=new Vec3(px+.5,y,pz+.5);
                if(!border.test(pos))continue;
                if(respawn!=null){
                    double dx=at.x()-respawn.x()-.5,dy=y-respawn.y()-.5,dz=at.z()-respawn.z()-.5;
                    if(dx*dx+dy*dy+dz*dz<24*24)continue;
                }
                var distance=players.spawnBand(at);
                if(distance==SpawnPlayerIndex.SpawnBand.BLOCKED)continue;
                var column=ChunkPos.containing(at.x(),at.z());
                if(!ticking.contains(column)||!world.available(column))continue;
                // Native spawns_in tests both corners of a newly crossed
                // chunk, not merely this candidate block within the border.
                if(!column.equals(origin)&&!wholeChunkInsideBorder(column))continue;
                // An already-picked pack can reject its distance before
                // further spawn facts. A new pack must consume its spawner
                // and size draws first, even if its selected type is too far.
                if(selected!=null&&distance==SpawnPlayerIndex.SpawnBand.FAR&&!spawnsFar(selected.type()))continue;
                String biome=world.biome(pos).orElse(null);
                if(biome==null)continue;
                var entries=spawnEntries(biome,category,pos);
                if(selected==null){
                    int weight=0;
                    for(var entry:entries)weight=Math.addExact(weight,entry.weight());
                    if(weight==0)break;
                    int roll=random.nextInt(weight);
                    for(var entry:entries){roll-=entry.weight();if(roll<0){selected=entry;break;}}
                    if(selected==null)break;
                    type=LiveResidentMobs.type(selected.type());
                    if(type==null)break;
                    steps=selected.sample(random);
                    if(distance==SpawnPlayerIndex.SpawnBand.FAR&&!spawnsFar(selected.type()))continue;
                }else if(entries.stream().noneMatch(selected::same))continue;
                if(!world.spawnPosition(selected.type(),pos))continue;
                if(!spawnLightAndGround(selected.type(),pos,difficulty,thundering.getAsBoolean()?10:darkening,random))continue;
                if(!world.canSpawnBody(pos,type.width(),type.height()))continue;
                var cost=settings.cost(biome,selected.type());
                if(!canCharge(pos,cost))continue;
                var site=audit==null?null:audit.site(selected.type(),pos);
                var constructed=draws==null?(audit==null?mobs.constructor(selected.type()):mobs.constructor(selected.type(),audit,site)):
                        mobs.constructor(selected.type(),draws);
                if(constructed==null)return made;
                float yaw=random.nextFloat()*360;
                if(!spawnWalkTarget(selected.type(),pos,darkening)
                        ||!world.spawnFluidFree(at,type.width(),type.height())
                        ||mobs.overlapsSpawn(at,type.width(),type.height(),phaseFullCut))continue;
                LiveResidentMobs.Spawn reserved;
                if(selected.type().equals("minecraft:zombie")&&difficulty==1){
                    // On Easy the local special multiplier is zero for every age, moon and inhabited time.
                    boolean halloween;
                    if(audit==null){var day=java.time.LocalDate.now();halloween=day.getMonthValue()==10&&day.getDayOfMonth()==31;}
                    else halloween=audit.halloween(site,()->{var day=java.time.LocalDate.now();return day.getMonthValue()==10&&day.getDayOfMonth()==31;});
                    var difficultyAt=phaseDifficulty==null?Optional.<calcite.game.LocalDifficulty>empty():phaseDifficulty.apply(pos);
                    var zero=difficultyAt.orElseGet(()->calcite.game.LocalDifficulty.at(calcite.game.LocalDifficulty.Base.EASY,0,0,0));
                    var zombie=calcite.world.StockZombieSpawn.draw(zero,packBaby,halloween,random);
                    packBaby=zombie.baby();
                    if(zombie.rider()==calcite.world.StockZombieSpawn.Rider.NEW_CHICKEN
                            ||zombie.rider()==calcite.world.StockZombieSpawn.Rider.NEARBY_CHICKEN&&mobs.chickenNear(at))break;
                    reserved=constructed.finish(at,yaw,null,zombie,null);
                }else if(category.equals("creature")){
                    reserved=constructed.finish(at,yaw,StockFarmSpawn.draw(selected.type(),biome,groupSize++,random),null,null);
                }else{
                    var blaze=selected.type().equals("minecraft:blaze")?calcite.world.StockMobSpawn.draw(random):null;
                    reserved=constructed.finish(at,yaw,null,null,blaze);
                }
                if(reserved==null||!gate.test(new LiveItemEntities.NaturalSpawn(
                        reserved.entity(),reserved.uuid(),reserved.type(),reserved.position(),reserved.yaw(),
                        type.health(),reserved.baby())))continue;
                activate.at(column);
                if(mobs.spawn(reserved)){
                    if(cost!=null&&cost.charge()!=0)charges.add(new Charge(pos,cost.charge()));
                    if(localCaps==null)players.charge(local,column);
                    else localCaps.charge(category.equals("monster")?SpawnLocalCaps.MONSTER:SpawnLocalCaps.CREATURE,column);
                    made++;if(made>=4)return made;
                }
            }
        }
        return made;
    }

    // Native entity_facts.types flags (FAR=4): the five currently supported
    // farm species have flags=13. Zombie (1) and blaze (3) do not.
    private static boolean spawnsFar(String type){
        return switch(type){
            case "minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep","minecraft:chicken"->true;
            default->false;
        };
    }

    private boolean canCharge(BlockPos pos,StockSpawnSettings.SpawnCost cost){
        if(cost==null||cost.charge()==0)return true;
        double potential=0;
        for(var charge:charges){
            var at=charge.position();
            double dx=(double)pos.x()-at.x(),dy=(double)pos.y()-at.y(),dz=(double)pos.z()-at.z();
            double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(distance==0)return false;
            potential+=charge.amount()/distance;
        }
        return potential*cost.charge()<=cost.budget();
    }

    List<StockSpawnSettings.Entry> spawnEntries(String biome,String category,BlockPos pos){
        var references=world.structureReferences(pos);
        java.util.Collection<String> names=references.isPresent()?references.get():settings.structures().keySet();
        if(category.equals("monster")&&names.contains("minecraft:fortress")&&world.netherBricksBelow(pos)){
            if(world.structureContains(pos,"minecraft:fortress",false,0))return StockSpawnSettings.FORTRESS_ENEMIES;
            // The failed nether-brick fast route may have evicted the reference
            // slot; native structure_mobs_for asks for it again before generic overrides.
            references=world.structureReferences(pos);
            names=references.isPresent()?references.get():settings.structures().keySet();
        }
        for(String name:names){
            var groups=settings.structures().get(name);
            if(groups==null)continue;
            var override=groups.get(category);
            if(override!=null&&world.structureContains(pos,name,override.piece(),override.padding()))
                return override.entries();
        }
        return settings.entries(biome,category);
    }

    boolean spawnWalkTarget(String type,BlockPos pos,int skyDarken){
        boolean monster=type.equals("minecraft:zombie")||type.equals("minecraft:blaze");
        if(!monster&&(type.equals("minecraft:mooshroom")?world.myceliumBelow(pos):world.grassBelow(pos)))return true;
        int raw=pos.x() < -30000000||pos.z() < -30000000||pos.x()>=30000000||pos.z()>=30000000
                ?15:Math.max(world.light(pos,true)-skyDarken,world.light(pos,false));
        float v=raw/15F,curved=v/(4F-3F*v);
        float cost=curved+monsterLight.ambient()*(1F-curved)-.5F;
        return monster?cost<=0:cost>=0;
    }

    boolean spawnLightAndGround(String type,BlockPos pos,int difficulty,int darkening,RandomGenerator random){
        boolean outside=pos.x() < -30000000||pos.z() < -30000000||pos.x()>=30000000||pos.z()>=30000000;
        return switch(type){
            case "minecraft:mooshroom","minecraft:cow","minecraft:sheep","minecraft:chicken","minecraft:pig" ->
                    (type.equals("minecraft:mooshroom")?world.myceliumBelow(pos):world.grassBelow(pos))
                    &&(outside||world.light(pos,true)>8||world.light(pos,false)>8);
            case "minecraft:blaze" -> difficulty!=0;
            case "minecraft:zombie" -> {
                if(difficulty==0)yield false;
                int sky=world.light(pos,true);
                if(sky>random.nextInt(32))yield false;
                int block=-1;
                if(monsterLight.blockLimit()<15){
                    block=world.light(pos,false);
                    if(block>monsterLight.blockLimit())yield false;
                }
                int effective=outside?15:Math.max(sky-darkening,block<0?world.light(pos,false):block);
                yield effective<=monsterLight.sample(random);
            }
            default -> false;
        };
    }

    private static int skyDarken(long time){
        double t=Math.floorMod(time,24000L)/24000.0-.25;
        if(t<0)t++;
        double eased=1-(Math.cos(t*Math.PI)+1)/2;
        double angle=t+(eased-t)/3;
        double darkness=1-(Math.cos(angle*Math.PI*2)*2+.5);
        return (int)(Math.max(0,Math.min(1,darkness))*11);
    }
}
