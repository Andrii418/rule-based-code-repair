grammar JavaLite;

// Program zawiera jedną klasę. Deklaracja pakietu i importy są opcjonalne.
// parser.program() tworzy korzeń drzewa rozbioru, a EOF wymaga dotarcia do końca wejścia.
program: packageDecl? importDecl* classDecl EOF;
packageDecl: 'package' qualifiedName ';';
importDecl: 'import' staticImport='static'? qualifiedName ('.' wildcard='*')? ';';
qualifiedName: ID ('.' ID)*;
annotation: '@' qualifiedName;
classDecl: annotation* 'public'? 'class' ID ('extends' superclass=qualifiedName)? LBRACE member* '}';
member: fieldDecl | methodDecl;
fieldDecl: modifier* type ID ('=' expr)? ';';
methodDecl: modifier* type ID '(' params? ')' throwsClause? block;
modifier: annotation | 'public' | 'protected' | 'private' | 'static' | 'final';
throwsClause: 'throws' qualifiedName (',' qualifiedName)*;
params: param (',' param)*;
param: annotation* type ID ('[' ']')?;
type: ('int' | 'double' | 'boolean' | 'void' | qualifiedName) ('[' ']')?;
block: LBRACE stmt* '}';
// Etykieta loopCondition oddziela warunek pętli for od wyrażenia aktualizującego.
stmt
    : block
    | type ID ('=' expr)? ';'
    | 'if' '(' expr ')' stmt ('else' stmt)?
    | 'while' '(' loopCondition=expr ')' stmt
    | 'do' stmt 'while' '(' expr ')' ';'
    | 'for' '(' forInit? ';' loopCondition=expr? ';' expr? ')' stmt
    | 'try' block catchClause+
    // W instrukcji `return a == b;` wyrażenie `a == b` jest dzieckiem węzła stmt.
    | 'return' expr? ';'
    | expr ';'
    ;
catchClause: 'catch' '(' qualifiedName ID ')' block;
forInit: type ID ('=' expr)? | expr;
// Kolejność leworekurencyjnych alternatyw ustala priorytet operatorów.
// Alternatywy z etykietą # BinaryExpr tworzą węzły BinaryExprContext odwiedzane przez visitBinaryExpr.
expr
    : expr '.' ID '(' args? ')'                    # MethodCallExpr
    | expr '.' ID                                 # MemberExpr
    | expr '[' expr ']'                            # IndexExpr
    | expr ('++'|'--')                            # PostfixExpr
    | '!' expr                                    # NotExpr
    | expr op=('*'|'/') expr                       # BinaryExpr
    | expr op=('+'|'-') expr                       # BinaryExpr
    | expr op=('<'|'<='|'>'|'>=') expr              # BinaryExpr
    | expr op=('=='|'!=') expr                     # BinaryExpr
    | expr op='&&' expr                            # BinaryExpr
    | expr op='||' expr                            # BinaryExpr
    | <assoc=right> expr op='=' expr              # AssignExpr
    | ID '(' args? ')'                            # CallExpr
    | '(' expr ')'                                # ParenExpr
    | 'new' qualifiedName '(' args? ')'           # NewObjectExpr
    | 'new' type '[' expr ']'                      # NewArrayExpr
    | ID                                         # IdExpr
    | INT                                        # IntExpr
    | DECIMAL                                    # DecimalExpr
    | STRING                                     # StringExpr
    | ('true'|'false'|'null')                     # LiteralExpr
    ;
args: expr (',' expr)*;
LBRACE: '{';
ID: [a-zA-Z_][a-zA-Z_0-9]*;
DECIMAL: [0-9]+ '.' [0-9]+;
INT: [0-9]+;
STRING: '"' ('\\' . | ~["\\])* '"';
// Kanał ukryty przechowuje komentarze i odstępy dla mechanizmu naprawy.
LINE_COMMENT: '//' ~[\r\n]* -> channel(HIDDEN);
BLOCK_COMMENT: '/*' .*? '*/' -> channel(HIDDEN);
WS: [ \t\r\n]+ -> channel(HIDDEN);
