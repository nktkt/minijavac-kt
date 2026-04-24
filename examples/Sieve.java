public class Sieve {
    public static void main(String[] args) {
        int n = 50;
        int[] sieve = new int[n + 1];
        int i = 2;
        while (i <= n) {
            if (sieve[i] == 0) {
                System.out.println(i);
                int j = i + i;
                while (j <= n) {
                    sieve[j] = 1;
                    j = j + i;
                }
            }
            i = i + 1;
        }
    }
}
