package calcite.world;

/** CAL-3243 native late write keeps the marker until the precise reached target. */
public final class MarkedLateEarlyRetrogenTest {
    public static void main(String... args)throws Exception{
        for(String mode:new String[]{"early_light","early_light_features","early_light_init","early_init","early_reached"})MarkedLateRetrogenTest.main(mode);
        System.out.println("ok");
    }
}
