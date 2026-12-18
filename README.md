# PatchCraft JavaLite

PatchCraft naprawia wybrane błędy w kodzie JavaLite, podzbiorze języka Java używanym w tym projekcie. Stosuje zdefiniowane reguły i pokazuje w raporcie, co zmienił, w której linii i dlaczego.

ANTLR 4 generuje lexer i parser na podstawie gramatyki `JavaLite.g4`. Lexer dzieli kod na tokeny, a parser sprawdza ich układ i buduje drzewo składniowe. Silnik dopasowuje reguły do błędów składni lub do fragmentów drzewa, po czym ponownie analizuje zmieniony kod.

## Wymagania

- JDK 17 lub nowszy

Maven Wrapper pobiera Maven 3.9.16 przy pierwszym uruchomieniu. Przykłady poleceń są zapisane dla PowerShella. Na Linuksie i macOS użyj `sh ./mvnw` z tymi samymi argumentami. Rozpakowanie dystrybucji na tych systemach wymaga `unzip`.

## Uruchomienie

Otwórz terminal w katalogu projektu, obok pliku `pom.xml`. Zbuduj projekt i otwórz okno programu.

```powershell
.\mvnw.cmd compile exec:java
```

Jeśli projekt jest już skompilowany, do ponownego otwarcia okna wystarczy `.\mvnw.cmd exec:java`.

1. Wybierz **Przykład 1–5** lub wklej własny kod po lewej. Kliknij **Napraw kod**, aby wyświetlić wynik.
2. Zielone fragmenty wyniku po prawej pokazują wprowadzone zmiany. Najedź na zmianę, żeby zobaczyć regułę i jej wyjaśnienie. Raport pokazuje też sugestie oraz błędy, których program nie umiał naprawić.
3. Przycisk **Zastosuj sugestię…** pozwala wybrać i zatwierdzić jedną zmianę w wyniku po prawej.
4. Przycisk **Kopiuj wynik** kopiuje poprawiony kod do schowka.

### IntelliJ IDEA

1. Otwórz `pom.xml` jako projekt Maven i wybierz JDK 17 lub nowszy jako SDK projektu.
2. Uruchom `.\mvnw.cmd generate-sources` w katalogu projektu. Maven utworzy `JavaLiteParser` i `JavaLiteLexer` w `target/generated-sources/antlr4`.
3. W panelu **Maven** wybierz **Reload All Maven Projects**, aby IntelliJ zaindeksował wygenerowane pliki.

## Testy i tryb plikowy

Testy automatyczne uruchomisz poleceniem `.\mvnw.cmd test`. Testy kompilują wybrane wyniki przez `javac` i sprawdzają zachowanie uruchomionych przykładów. GitHub Actions uruchamia ten sam zestaw na JDK 17 przy pull requestach.

Możesz też uruchomić naprawę bezpośrednio na pliku.

```powershell
.\mvnw.cmd compile exec:java '-Dexec.args=examples/broken.java examples/fixed.java'
```

Program odczyta `examples/broken.java`, zapisze wynik automatycznych napraw do `examples/fixed.java` i wypisze raport w terminalu. Sugestie, takie jak zmiana granicy pętli w tym przykładzie, można przejrzeć w raporcie i wprowadzić ręcznie.

Jedno uruchomienie może zastosować do 10 automatycznych zmian. Jeśli po osiągnięciu limitu pozostaną błędy lub poprawki, raport wskaże, gdzie przerwano pracę, a tryb plikowy zakończy się kodem `1`.

## Reguły naprawy

| Reguła | Rozpoznawany przypadek | Wynik |
| --- | --- | --- |
| R01 | Brak średnika, np. po `int x = 1` | Wstawia `;`. |
| R02 | Brak `{` po nagłówku klasy lub metody albo brak `}` przed `else`, przed końcowym `while` w `do...while` lub na końcu kodu | Wstawia brakującą klamrę w rozpoznanym miejscu. |
| R03 | Przypisanie w warunku `if`, np. `if (x = 5)` | Zmienia `=` na `==` automatycznie, gdy obie strony mają rozpoznany typ liczbowy. W pozostałych przypadkach podaje sugestię. |
| R04 | `a == b`, gdy obie zmienne mają rozpoznany typ `String` | Zmienia porównanie na `a.equals(b)`. |
| R05 | `i <= arr.length` w prostym warunku pętli `while` lub `for` z bezpośrednim dostępem `arr[i]` przed zmianą indeksu lub tablicy | Sugeruje zmianę granicy na `i < arr.length`. |
| R06 | `string name` w rozpoznanej pozycji typu | Poprawia pisownię na `String name`. |
| R07 | `arr.lenght`, gdy `arr` jest rozpoznane jako tablica | Zmienia nazwę na `arr.length`. |
| R08 | `x = 5;`, gdy silnik nie zna deklaracji `x` i może ustalić typ na podstawie literału | Wstawia `int x;` przed przypisaniem. |
| R09 | Wykonanie metody o typie innym niż `void` może dojść do końca bez zwrócenia wartości | Zgłasza ostrzeżenie w raporcie. |
| R10 | Pojedynczy minus w zapisie `i-;` | Zmienia zapis na `i--;` i prosi w raporcie o sprawdzenie zamiaru. |

## Zakres i ograniczenia

Gramatyka obsługuje opcjonalną deklarację `package`, jedną klasę, pola, metody, wybrane typy proste, typ `String`, tablice jednowymiarowe, podstawowe wyrażenia oraz wywołania metod. Rozpoznaje też bloki, `if/else`, pętle `while`, `do...while` i `for`, instrukcje `return` oraz operatory `++` i `--`.

Weryfikacja polega na ponownym parsowaniu według gramatyki JavaLite. Sprawdź raport przed użyciem wyniku, zwłaszcza gdy poprawka zmienia granicę pętli, warunek lub zakres bloku. R02 obejmuje wybrane pozycje klamer, a R06, R07 i R10 dotyczą konkretnych zapisów z tabeli.

Silnik ustala typy zmiennych na podstawie deklaracji w analizowanej klasie i ich zakresu. R04 wywołuje `.equals()` na lewej zmiennej, więc jej wartość `null` może spowodować wyjątek. R08 rozpoznaje typy `int`, `double`, `boolean` i `String` na podstawie literałów. Analiza `javac` wskazuje ścieżki bez `return` oraz wybrane niezgodności typów w rozpoznanym kodzie. Gdy brakuje typów zewnętrznych, R09 może zgłosić prostą ścieżkę widoczną w składni metody.

## Pliki projektu

- [JavaLite.g4](src/main/antlr4/System/JavaLite.g4) zawiera gramatykę JavaLite.
- [RepairEngine.java](src/main/java/System/RepairEngine.java) analizuje kod, stosuje reguły i weryfikuje wynik.
- [Main.java](src/main/java/System/Main.java) uruchamia okno lub tryb plikowy.
- [RepairWindow.java](src/main/java/System/RepairWindow.java) obsługuje okno do wklejania kodu.
- [RepairEngineTest.java](src/test/java/System/RepairEngineTest.java) zawiera testy napraw i przypadki, w których kod powinien pozostać bez zmian.
- [broken.java](examples/broken.java) zawiera przykładowy kod do naprawy.
