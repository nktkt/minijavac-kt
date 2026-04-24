public class BadShadow {
    public static void main(String[] args) {
        int x = 1;
        {
            int x = 2;
            System.out.println(x);
        }
    }
}
