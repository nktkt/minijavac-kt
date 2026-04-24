public class BadTypes {
    public static void main(String[] args) {
        int x = 1;
        boolean b = x + 1;
        if (x) {
            System.out.println("no");
        }
    }
}
