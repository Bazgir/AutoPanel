package se.autopanel;
import java.io.*; import java.nio.file.*;
public class U {
  static int bad=0; static void t(String n, boolean ok){ System.out.println((ok?"ok   ":"FAIL ")+n); if(!ok) bad++; }
  static void w(File f,String s) throws Exception { Files.write(f.toPath(), s.getBytes()); }
  static String r(File f) throws Exception { return new String(Files.readAllBytes(f.toPath())); }
  static boolean fails(java.util.concurrent.Callable<?> c){ try{ c.call(); return false; }catch(Exception e){ return true; } }
  public static void main(String[] x) throws Exception {
    final File d=Files.createTempDirectory("fo").toFile(), a=new File(d,"a"), b=new File(d,"b"), out=new File(d,"outside"); a.mkdir(); b.mkdir(); out.mkdir(); w(new File(out,"keep"),"K");
    File p=new File(a,"p.jpg"); w(p,"one"); w(new File(b,"p.jpg"),"old");
    File c=FileOps.copy(p,b,null); t("copy picks a new name", c.getName().equals("p (2).jpg") && r(new File(b,"p.jpg")).equals("old"));
    t("copy next to itself", FileOps.copy(p,a,null).getName().equals("p (2).jpg"));
    final File sub=new File(a,"sub/deep"); sub.mkdirs(); w(new File(sub,"f"),"x");
    t("no copy into itself", fails(()->FileOps.copy(a,sub,null))); t("no move into itself", fails(()->FileOps.move(a,sub,null))); t("still there", r(new File(sub,"f")).equals("x"));
    File m=FileOps.move(new File(a,"sub"),b,null); t("move folder", r(new File(m,"deep/f")).equals("x") && !new File(a,"sub").exists());
    t("move to same folder", FileOps.move(p,a,null).equals(p) && p.exists());
    Files.createSymbolicLink(new File(a,"ln").toPath(), out.toPath());
    t("link is outside", !FileOps.inside(a,new File(a,"ln/keep"))); t("dotdot is outside", !FileOps.inside(a,new File(a,"../b"))); t("sibling prefix", !FileOps.inside(a,new File(d,"ab"))); t("child inside", FileOps.inside(a,p));
    File cc=FileOps.copy(a,b,null); t("copy skips links", !new File(cc,"ln").exists());
    t("delete keeps link target", FileOps.delete(a) && !a.exists() && r(new File(out,"keep")).equals("K"));
    t("names", FileOps.goodName("a b.txt") && !FileOps.goodName("..") && !FileOps.goodName("a/b") && !FileOps.goodName(" ") && !FileOps.goodName(null));
    String s=Pin.make("1234"); long n=System.nanoTime(); t("pin right", Pin.check(s,"1234")); System.out.println("     ms "+(System.nanoTime()-n)/1000000); t("pin wrong", !Pin.check(s,"1235")&&!Pin.check("junk","1234")&&!Pin.check("","")); t("salted", !Pin.make("1234").equals(s) && !s.contains("1234"));
    System.out.println(bad+" failed"); } }
