package calcite.world;

/** Real paired lethal attack, then a second actual lethal attack whose player
 * disconnects before the victim's death owner settles. No synthetic damage. */
public final class StockDirectPlayerKillScoreTcpTest {
    public static void main(String[] args)throws Exception{
        StockDeathScoreTcpTest.run(StockDeathScoreTcpTest.Scene.DIRECT);
        StockDeathScoreTcpTest.run(StockDeathScoreTcpTest.Scene.TEAM);
        StockDeathScoreTcpTest.run(StockDeathScoreTcpTest.Scene.RETIRED);
    }
}
