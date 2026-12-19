                                                                                        
public class Live {
    static int round;

    static String word() { return "before"; }

    public static void main(String[] args) throws Exception {
        for (; round < 200; round++) {
            System.out.println(word());
            Thread.sleep(50);
        }
    }
}
