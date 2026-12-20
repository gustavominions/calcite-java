package calcite;

public final class StockMetadataCadenceTest {
    private static void ticksUntilSave(StockMetadataCheckpoint checkpoint,int turns,int nextInterval){
        for(int i=1;i<turns;i++)if(checkpoint.due(nextInterval))throw new AssertionError("early save at "+i);
        if(!checkpoint.due(nextInterval))throw new AssertionError("missed save at "+turns);
    }

    public static void main(String[] args){
        var checkpoint=new StockMetadataCheckpoint();
        ticksUntilSave(checkpoint,6000,75_000);
        ticksUntilSave(checkpoint,75_000,300);
        checkpoint.bringForward(6000);
        ticksUntilSave(checkpoint,300,6000);
        checkpoint.bringForward(150);
        checkpoint.bringForward(12_000);
        ticksUntilSave(checkpoint,150,12_000);
        checkpoint.bringForward(100);
        ticksUntilSave(checkpoint,100,100);
        ticksUntilSave(checkpoint,100,100);
        System.out.println("stock metadata cadence: dynamic reset and only-nearer deadline updates");
    }
}
