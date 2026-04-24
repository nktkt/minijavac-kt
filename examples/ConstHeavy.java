public class ConstHeavy {
    public static void main(String[] args) {
        int a = 2 + 3 * 4 - 5;           // folds to 9
        int b = (10 + 20) * (5 - 2);     // folds to 90
        int c = 1024 / 8 % 17;           // folds to 9 (128 % 17)
        int d = -7 * -8;                 // folds to 56
        boolean p = 3 < 5 && 7 > 2;      // folds to true
        boolean q = 1 == 2 || 4 != 5;    // folds to true
        boolean r = !(10 <= 3);          // folds to true
        if (p && q && r) {
            System.out.println(a + b + c + d);  // prints 164 via println(int)
        }
    }
}
