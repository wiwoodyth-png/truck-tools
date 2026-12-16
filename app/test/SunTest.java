import com.woody.trucktools.Sun;
import java.time.*;
public class SunTest {
    static int fails=0;
    static void check(String what,double got,double want,double tol){
        boolean ok=Math.abs(got-want)<=tol; if(!ok)fails++;
        System.out.printf("%s %-50s got %7.2f want %7.2f%n",ok?"PASS":"FAIL",what,got,want);
    }
    static long t(String s){return ZonedDateTime.parse(s).toInstant().toEpochMilli();}
    public static void main(String[] a){
        double lat=37.7749, lon=-122.4194;
        // max elevation at solstices: 90 - lat + decl
        double maxJ=-99,maxD=-99;
        for(int m=0;m<24*60;m++){maxJ=Math.max(maxJ,Sun.elevation(t("2026-06-21T00:00:00-07:00")+m*60000L,lat,lon));
                                  maxD=Math.max(maxD,Sun.elevation(t("2026-12-21T00:00:00-08:00")+m*60000L,lat,lon));}
        check("SF June solstice noon",maxJ,90-lat+23.44,0.3);
        check("SF Dec solstice noon",maxD,90-lat-23.44,0.3);
        // NOAA: SF sunset 2026-12-15 ~16:52 PST -> apparent -0.833 incl refraction; geometric ~ -0.83
        check("SF sunset 15 Dec 16:52 PST (geometric ~-0.8)",Sun.elevation(t("2026-12-15T16:52:00-08:00"),lat,lon),-0.8,0.6);
        check("SF sunrise 21 Jun 05:48 PDT",Sun.elevation(t("2026-06-21T05:48:00-07:00"),lat,lon),-0.8,0.6);
        check("midnight is well below horizon",Sun.elevation(t("2026-12-15T00:00:00-08:00"),lat,lon),-75,5);
        check("level at -10 deg = night",Sun.level(-10,20,100,-6,10),20,0);
        check("level at 15 deg = day",Sun.level(15,20,100,-6,10),100,0);
        check("level midway = average",Sun.level(2,20,100,-6,10),60,0);
        int prev=-1; boolean mono=true; for(double e=-8;e<=12;e+=0.1){int l=Sun.level(e,20,100,-6,10); if(l<prev)mono=false; prev=l;}
        check("level never decreases as sun rises",mono?1:0,1,0);
        System.out.println(fails==0?"ALL PASSED":fails+" FAILED"); System.exit(fails==0?0:1);
    }
}
