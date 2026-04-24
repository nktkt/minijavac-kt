public class Queens {
    public static boolean unsafe(int[] col, int row) {
        int i = 0;
        while (i < row) {
            int diff = col[row] - col[i];
            if (diff < 0) {
                diff = -diff;
            }
            if (col[i] == col[row] || diff == row - i) {
                return true;
            }
            i = i + 1;
        }
        return false;
    }

    public static int solve(int[] col, int n, int row) {
        if (row == n) {
            return 1;
        }
        int count = 0;
        int c = 0;
        while (c < n) {
            col[row] = c;
            if (!unsafe(col, row)) {
                count = count + solve(col, n, row + 1);
            }
            c = c + 1;
        }
        return count;
    }

    public static void main(String[] args) {
        int n = 8;
        int[] col = new int[n];
        int s = solve(col, n, 0);
        System.out.println("N-queens solutions for n=" + n + ": " + s);
    }
}
