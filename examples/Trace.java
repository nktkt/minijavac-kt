public class Trace {
    public static int access(int[] a, int i) {
        return a[i];
    }

    public static void main(String[] args) {
        int[] a = new int[3];
        a[0] = 10;
        a[1] = 20;
        a[2] = 30;
        int v = access(a, 5);
        System.out.println(v);
    }
}
