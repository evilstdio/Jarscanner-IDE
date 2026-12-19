import java.util.*;

                                                                                                   
public class Puzzle {
    enum Color { RED, GREEN, BLUE }

    private static final int KEY = 23;
    private static final int[] T = {7, 11, 13};
    private static final String[] LIST = new String[3];
    private static int x = 5;
    static final long BIG = 1234567890123L;

    static {
        LIST[0] = open("\177rx~z", 23);
        LIST[1] = deep("oJFFE", 42);
        LIST[2] = "plain";
    }

    static String open(String s, int k) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) c[i] ^= (char) (k ^ (i % 3 == 5 ? 1 : 0));
        return new String(c);
    }

    static String deep(String s, int k) {
        byte[] b = Base64.getDecoder().decode(Base64.getEncoder().encode(s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (true) {
            switch (at < b.length ? 1 : 0) {
                case 1: out.append((char) (b[at++] ^ k)); continue;
                default: return out.reverse().reverse().toString();
            }
        }
    }

    static String traced(String s) {
        StackTraceElement e = new Throwable().getStackTrace()[1];
        int k = (e.getClassName() + e.getMethodName()).hashCode() & 15;
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) c[i] += k;
        return new String(c);
    }

    static String counter(String s) { return s + x++; }

    static int hard(int a) {
        int r = 0;
        for (int i = 0; i < 100; i++) r = r * 31 + (a ^ i);
        return r;
    }

    static int flow(int n) {
        int unused = 3;
        if (KEY * 2 + 1 == 47) n += 1; else n -= 100;
        if ((KEY ^ 23) != 0) throw new IllegalStateException("never");
        int state = 2;
        switch (state) {
            case 1: return -1;
            case 2: n *= 3; break;
            default: return -2;
        }
        try { n += T[1]; } catch (RuntimeException e) { throw e; }
        try { n /= (n - n); } catch (ArithmeticException e) { n++; }
        return n;
    }

    public static void main(String[] args) {
        System.out.println(open("\177r{{x", 23) + " " + deep("]EXFN", 42) + " " + LIST[0] + LIST[1] + LIST[2]);
        System.out.println(traced("abc").length() + " " + counter("n") + counter("n") + " " + hard(99) + " " + flow(4) + " " + BIG);
        for (Color c : Color.values()) System.out.print(c + " " + Color.valueOf(c.name()).ordinal() + " ");
        System.out.println(Math.max(3, 4) + Integer.toString(255, 16) + "abc".substring(1) + (char) ('a' + 2));
        long l = 5; l <<= 3; double d = 0.1 + 0.2; float f = 1f / 3;
        System.out.println(l + " " + d + " " + f + " " + (int) 3.99 + " " + (5 > 3 ? "yes" : "no"));
    }
}
