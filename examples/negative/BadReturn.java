public class BadReturn {
    public static int pick(int x) {
        if (x > 0) {
            return 1;
        }
    }

    public static void main(String[] args) {
        System.out.println(pick(5));
    }
}
