public class Fib {
    public static int fib(int n) {
        if (n < 2) {
            return n;
        }
        return fib(n - 1) + fib(n - 2);
    }

    public static void main(String[] args) {
        int i = 0;
        while (i < 10) {
            System.out.println(fib(i));
            i = i + 1;
        }
    }
}
