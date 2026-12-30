package calcite.world;

import calcite.world.FeatureRegion.Pos;

final class CommonNeighborTopology {
    private static final int DOWN=0,UP=1,WATER=1;

    private CommonNeighborTopology() {}

    static boolean handles(String shape) {
        return switch(shape) {
            case "LeavesBlock","FireBlock","SoulFireBlock","BeehiveBlock","ScaffoldingBlock","CampfireBlock",
                    "MangroveRootsBlock","SlabBlock","ChainBlock","TrapDoorBlock","BaseRailBlock","EnderChestBlock",
                    "BarrierBlock","CandleBlock","ConduitBlock","CopperGolemStatueBlock","DecoratedPotBlock","DriedGhastBlock",
                    "HeavyCoreBlock","LightBlock","LightningRodBlock","SculkSensorBlock","SculkShriekerBlock","ShelfBlock",
                    "SignBlock","WaterloggedTransparentBlock","JukeboxBlock" -> true;
            default -> false;
        };
    }

    static int update(String shape,FeaturePredicates predicates,FeatureRegion world,Pos pos,int state,int direction,int neighbor) {
        var facts=world.facts();
        return switch(shape) {
            case "LeavesBlock" -> {
                waterTick(world,pos,state);
                if(FeaturePredicates.integerProperty(state,"distance",7)!=facts.leafDistance(neighbor)+1)blockTick(world,pos,state);
                yield state;
            }
            case "FireBlock" -> predicates.survives(world,pos,state)?fire(predicates,world,pos,state):FeatureRegion.AIR;
            case "SoulFireBlock" -> predicates.survives(world,pos,state)?SurfaceAssets.state("minecraft:soul_fire"):FeatureRegion.AIR;
            case "BeehiveBlock" -> {
                if(facts.shape(neighbor).equals("FireBlock")&&world.occupiedWorldgenHive(pos))
                    throw new FeatureRegion.OutOfRegion();
                yield state;
            }
            case "ScaffoldingBlock" -> {
                waterTick(world,pos,state);
                blockTick(world,pos,state);
                yield state;
            }
            case "JukeboxBlock" -> playlistMode(predicates,world,pos,state);
            case "CampfireBlock" -> {
                waterTick(world,pos,state);
                yield direction==DOWN?FeatureFacts.property(state,"signal_fire",
                        Boolean.toString(FeatureFacts.block(neighbor).equals("minecraft:hay_block"))):state;
            }
            default -> {
                if(!handles(shape))throw new IllegalArgumentException("not a common stock neighbor shape: "+shape);
                waterTick(world,pos,state);
                yield state;
            }
        };
    }

    /** Native JukeboxBlock.updateShape recomputes from the actual above
     * block on every direction. Stock state topology only; no BE/player or
     * playlist ticker admission. The official tag's current ten members are
     * chest variants, all of which require a single chest. */
    private static int playlistMode(FeaturePredicates predicates,FeatureRegion world,Pos pos,int state) {
        int above=world.state(pos.move(0,1,0));
        boolean mode=false;
        if(predicates.member(above,"minecraft:jukebox_containers")){
            String kind=StockTemplateBlockEntities.typeForStockBlock(FeatureFacts.blockId(above));
            if(kind!=null&&switch(kind){
                case "minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:shulker_box",
                        "minecraft:dispenser","minecraft:dropper","minecraft:crafter","minecraft:hopper",
                        "minecraft:furnace","minecraft:blast_furnace","minecraft:smoker","minecraft:brewing_stand",
                        "minecraft:chiseled_bookshelf","minecraft:decorated_pot","minecraft:jukebox","minecraft:shelf" -> true;
                default -> false;
            }){
                String shape=world.facts().shape(above);
                mode=(!shape.equals("ChestBlock")&&!shape.equals("CopperChestBlock"))
                        ||FeatureFacts.property(above,"type","single")==above;
            }
        }
        return FeatureFacts.property(state,"playlist_mode",Boolean.toString(mode));
    }

    private static int fire(FeaturePredicates predicates,FeatureRegion world,Pos pos,int previous) {
        var facts=world.facts();
        int below=world.state(pos.move(0,-1,0));
        if(predicates.member(below,"minecraft:soul_fire_base_blocks"))return SurfaceAssets.state("minecraft:soul_fire");
        int fire=SurfaceAssets.state("minecraft:fire");
        if(!facts.canBurn(below)&&!facts.sturdy(below,UP)) {
            for(int side=UP;side<6;side++) {
                int beside=world.state(NetherDecoration.moved(pos,NetherDecoration.SIDES[side]));
                fire=FeatureFacts.property(fire,FeaturePredicates.direction(side),Boolean.toString(facts.canBurn(beside)));
            }
        }
        int age=FeaturePredicates.integerProperty(previous,"age",0);
        return FeatureFacts.property(fire,"age",Integer.toString(age));
    }

    private static void waterTick(FeatureRegion world,Pos pos,int state) {
        if(FeatureFacts.property(state,"waterlogged","true")==state)world.schedule(true,WATER,pos,0);
    }

    private static void blockTick(FeatureRegion world,Pos pos,int state) {
        world.schedule(false,FeatureFacts.blockId(state),pos,0);
    }
}
