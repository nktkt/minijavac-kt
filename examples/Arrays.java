public class Arrays {
    public static void printChars(char[] a, int n) {
        int i = 0;
        while (i < n) {
            System.out.print(a[i]);
            i = i + 1;
        }
        System.out.println();
    }

    public static int countTrue(boolean[] a) {
        int count = 0;
        int i = 0;
        while (i < a.length) {
            if (a[i]) {
                count = count + 1;
            }
            i = i + 1;
        }
        return count;
    }

    public static void main(String[] args) {
        // char[]
        char[] msg = new char[13];
        msg[0] = 'H'; msg[1] = 'e'; msg[2] = 'l'; msg[3] = 'l'; msg[4] = 'o';
        msg[5] = ','; msg[6] = ' ';
        msg[7] = 'W'; msg[8] = 'o'; msg[9] = 'r'; msg[10] = 'l'; msg[11] = 'd';
        msg[12] = '!';
        printChars(msg, 13);

        // boolean[]
        boolean[] flags = new boolean[6];
        flags[0] = true; flags[1] = false; flags[2] = true;
        flags[3] = true; flags[4] = false; flags[5] = true;
        System.out.println("true count: " + countTrue(flags));

        // String[] usable anywhere now
        String[] names = new String[3];
        names[0] = "alice"; names[1] = "bob"; names[2] = "charlie";
        int i = 0;
        while (i < names.length) {
            System.out.println(names[i]);
            i = i + 1;
        }
    }
}
