public class BubbleSort {
    public static void sort(int[] a) {
        int n = a.length;
        for (int i = 0; i < n - 1; i = i + 1) {
            for (int j = 0; j < n - 1 - i; j = j + 1) {
                if (a[j] > a[j + 1]) {
                    int t = a[j];
                    a[j] = a[j + 1];
                    a[j + 1] = t;
                }
            }
        }
    }

    public static void print(int[] a) {
        int i = 0;
        while (i < a.length) {
            System.out.println(a[i]);
            i = i + 1;
        }
    }

    public static void main(String[] args) {
        int[] a = new int[6];
        a[0] = 5;
        a[1] = 2;
        a[2] = 4;
        a[3] = 6;
        a[4] = 1;
        a[5] = 3;
        sort(a);
        print(a);
    }
}
