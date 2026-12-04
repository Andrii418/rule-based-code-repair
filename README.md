# PatchCraft JavaLite

PatchCraft naprawia wybrane błędy w kodzie JavaLite, podzbiorze języka Java używanym w tym projekcie. Stosuje zdefiniowane reguły i pokazuje w raporcie, co zmienił, w której linii i dlaczego.

ANTLR 4 generuje lexer i parser na podstawie gramatyki `JavaLite.g4`. Lexer dzieli kod na tokeny, a parser sprawdza ich układ i buduje drzewo składniowe. Silnik dopasowuje reguły do błędów składni lub do fragmentów drzewa, po czym ponownie analizuje zmieniony kod.

## Wymagania

- JDK 17 lub nowszy
- Maven 3.9 lub nowszy

## Uruchomienie

Otwórz terminal w katalogu projektu, obok pliku `pom.xml`. Zbuduj projekt i otwórz okno programu.

```powershell
mvn compile exec:java
```

Jeśli projekt jest już skompilowany, do ponownego otwarcia okna wystarczy `mvn exec:java`.

1. Wklej kod JavaLite w lewe pole i kliknij **Napraw kod**.
2. Sprawdź wynik po prawej i raport pod polami z kodem. Raport pokazuje również błędy, których program nie umiał naprawić.
3. Przycisk **Kopiuj wynik** kopiuje poprawiony kod do schowka.

## Testy i tryb plikowy

Testy automatyczne uruchomisz poleceniem `mvn test`. Po zbudowaniu projektu możesz też uruchomić naprawę na pliku. Polecenie poniżej jest zapisane dla PowerShella.

```powershell
mvn exec:java '-Dexec.args=examples/broken.java examples/fixed.java'
```

Program odczyta `examples/broken.java`, zapisze wynik do `examples/fixed.java` i wypisze raport w terminalu.

## Reguły naprawy

| Reguła | Rozpoznawany przypadek | Wynik |
| --- | --- | --- |
| R01 | Brak średnika, np. po `int x = 1` | Wstawia `;`. |
| R02 | Brak `{` po nagłówku klasy lub metody albo brak `}` przed `else`, przed końcowym `while` w `do...while` lub na końcu kodu | Wstawia brakującą klamrę w rozpoznanym miejscu. |
| R03 | Przypisanie w warunku `if`, np. `if (x = 5)` | Zmienia warunek na `if (x == 5)`. |
| R04 | `a == b`, gdy obie zmienne mają rozpoznany typ `String` | Zmienia porównanie na `a.equals(b)`. |
| R05 | `i <= arr.length` w prostym warunku pętli `while` lub `for`, gdy `arr` jest rozpoznane jako tablica | Zmienia granicę na `i < arr.length`. |
| R06 | `string name` w rozpoznanej pozycji typu | Poprawia pisownię na `String name`. |
| R07 | `arr.lenght`, gdy `arr` jest rozpoznane jako tablica | Zmienia nazwę na `arr.length`. |
| R08 | `x = 5;`, gdy silnik nie zna deklaracji `x` i może ustalić typ na podstawie literału | Wstawia `int x;` przed przypisaniem. |
| R09 | Metoda o typie innym niż `void` bez żadnej instrukcji `return` | Zgłasza ostrzeżenie. |
| R10 | Pojedynczy minus w zapisie `i-;` | Zmienia zapis na `i--;` i prosi w raporcie o sprawdzenie zamiaru. |

## Zakres i ograniczenia

Gramatyka obsługuje opcjonalną deklarację `package`, jedną klasę, pola, metody, wybrane typy proste, typ `String`, tablice jednowymiarowe, podstawowe wyrażenia oraz wywołania metod. Rozpoznaje też bloki, `if/else`, pętle `while`, `do...while` i `for`, instrukcje `return` oraz operatory `++` i `--`.

Weryfikacja polega na ponownym parsowaniu według gramatyki JavaLite. Sprawdź raport przed użyciem wyniku, zwłaszcza gdy poprawka zmienia granicę pętli, warunek lub zakres bloku. R02 obejmuje wybrane pozycje klamer, a R06, R07 i R10 dotyczą konkretnych zapisów z tabeli.

Silnik korzysta z uproszczonej mapy typów. Zmienne o tej samej nazwie w różnych blokach mogą zostać pomylone. R04 wywołuje `.equals()` na lewej zmiennej, więc jej wartość `null` może spowodować wyjątek. R08 rozpoznaje typy `int`, `double`, `boolean` i `String` na podstawie literałów. R09 sprawdza obecność `return` w metodzie. Ustalenie, czy metoda zwraca wartość na każdej ścieżce wykonania, wymaga osobnej analizy.

## Pliki projektu

- [JavaLite.g4](src/main/antlr4/System/JavaLite.g4) zawiera gramatykę JavaLite.
- [RepairEngine.java](src/main/java/System/RepairEngine.java) analizuje kod, stosuje reguły i weryfikuje wynik.
- [Main.java](src/main/java/System/Main.java) uruchamia okno lub tryb plikowy.
- [RepairWindow.java](src/main/java/System/RepairWindow.java) obsługuje okno do wklejania kodu.
- [RepairEngineTest.java](src/test/java/System/RepairEngineTest.java) zawiera testy napraw i przypadki, w których kod powinien pozostać bez zmian.
- [broken.java](examples/broken.java) zawiera przykładowy kod do naprawy.
