/*
 * Decompiled with CFR 0.152.
 */
package net.hackermdch.exparticle.util;

import java.util.ArrayList;
import java.util.Objects;
import net.hackermdch.exparticle.util.EnumToken;
import net.hackermdch.exparticle.util.Expression;
import net.hackermdch.exparticle.util.Lexer;
import net.hackermdch.exparticle.util.Optimize;
import net.hackermdch.exparticle.util.Token;

public class Parser {
    public static Expression[] parseBlock(Lexer lexer) {
        ArrayList<Expression> exps = new ArrayList<Expression>();
        while (!Parser.isEnd(lexer.peekToken())) {
            Expression exp = Parser.parseExp(lexer);
            exps.add(exp);
            if (lexer.peekToken().enumToken != EnumToken.SEMI) continue;
            lexer.nextToken();
        }
        return exps.toArray(new Expression[0]);
    }

    private static Expression parseAssignOrFunctionCallExp(Lexer lexer) {
        try {
            lexer.snapshot();
            Expression exp = Parser.parseAssignExp(lexer);
            lexer.popSnapshot();
            return exp;
        }
        catch (RuntimeException var3) {
            lexer.recovery();
            if (lexer.peekToken().enumToken == EnumToken.LPAREN) {
                return Parser.parseParenExp(lexer);
            }
            lexer.snapshot();
            lexer.nextIdentifier();
            Token token = lexer.peekToken();
            lexer.recovery();
            if (Objects.requireNonNull(token.enumToken) == EnumToken.LPAREN) {
                return Parser.parseFunctionCallExp(lexer);
            }
            return Parser.parseIdentifier(lexer);
        }
    }

    private static Expression parseAssignExp(Lexer lexer) {
        Expression[] vars = Parser.parseVars(lexer);
        lexer.nextToken(EnumToken.ASSIGN);
        Expression[] exps = Parser.parseExps(lexer);
        if (vars.length != exps.length) {
            throw new RuntimeException("assign expression's vars and exps length not equals");
        }
        return new Expression.AssignExp(lexer.line(), vars, exps);
    }

    private static Expression[] parseVars(Lexer lexer) {
        ArrayList<Expression> vars = new ArrayList<Expression>();
        vars.add(Parser.parseVar(lexer));
        while (lexer.peekToken().enumToken == EnumToken.COMMA) {
            lexer.nextToken();
            vars.add(Parser.parseVar(lexer));
        }
        return vars.toArray(new Expression[0]);
    }

    private static Expression parseVar(Lexer lexer) {
        return switch (lexer.peekToken().enumToken) {
            case EnumToken.LPAREN -> Parser.parseVarMatrix(lexer);
            case EnumToken.IDENTIFIER -> Parser.parseIdentifier(lexer);
            default -> throw new RuntimeException("not a var");
        };
    }

    private static Expression parseVarMatrix(Lexer lexer) {
        Expression exp = Parser.parseParenExp(lexer);
        if (!(exp instanceof Expression.NameMatrixExp)) {
            throw new RuntimeException("not a var matrix");
        }
        return exp;
    }

    private static Expression[] parseExps(Lexer lexer) {
        ArrayList<Expression> exps = new ArrayList<Expression>();
        exps.add(Parser.parseExp(lexer));
        while (lexer.peekToken().enumToken == EnumToken.COMMA) {
            lexer.nextToken();
            exps.add(Parser.parseExp(lexer));
        }
        return exps.toArray(new Expression[0]);
    }

    private static Expression parseExp(Lexer lexer) {
        return Parser.parseExp8(lexer);
    }

    private static Expression parseIdentifier(Lexer lexer) {
        Token token = lexer.nextIdentifier();
        return new Expression.NameExp(token.line, token.token);
    }

    private static Expression parseFunctionCallExp(Lexer lexer) {
        Token name = lexer.nextIdentifier();
        int line = lexer.nextToken((EnumToken)EnumToken.LPAREN).line;
        Expression[] exps = lexer.peekToken().enumToken != EnumToken.RPAREN ? Parser.parseExps(lexer) : new Expression[]{};
        int lastLine = lexer.nextToken((EnumToken)EnumToken.RPAREN).line;
        return new Expression.FunctionCallExp(line, lastLine, name.token, exps);
    }

    private static Expression parseParenExp(Lexer lexer) {
        int line = lexer.nextToken((EnumToken)EnumToken.LPAREN).line;
        ArrayList<Expression[]> exps = new ArrayList<Expression[]>();
        Expression[] expRow = Parser.parseExps(lexer);
        exps.add(expRow);
        int row = 1;
        int col = expRow.length;
        boolean isInt = true;
        boolean isFloat = true;
        boolean isVar = true;
        if (Parser.checkInt(expRow)) {
            isInt = false;
        }
        if (Parser.checkFloat(expRow)) {
            isFloat = false;
        }
        if (Parser.checkVar(expRow)) {
            isVar = false;
        }
        while (lexer.peekToken().enumToken == EnumToken.DCOMMA) {
            lexer.nextToken();
            expRow = Parser.parseExps(lexer);
            if (expRow.length != col) {
                throw new RuntimeException("bad matrix");
            }
            exps.add(expRow);
            ++row;
            if (isInt && Parser.checkInt(expRow)) {
                isInt = false;
            }
            if (isFloat && Parser.checkFloat(expRow)) {
                isFloat = false;
            }
            if (!isVar || !Parser.checkVar(expRow)) continue;
            isVar = false;
        }
        int lastLine = lexer.nextToken((EnumToken)EnumToken.RPAREN).line;
        if (row == 1 && col == 1) {
            return ((Expression[])exps.getFirst())[0];
        }
        if (isInt) {
            int[][] val = new int[row][col];
            for (int i = 0; i < row; ++i) {
                expRow = (Expression[])exps.get(i);
                for (int j = 0; j < col; ++j) {
                    val[i][j] = ((Expression.IntegerExp)expRow[j]).val;
                }
            }
            return new Expression.IntegerMatrixExp(line, lastLine, val);
        }
        if (isFloat) {
            double[][] val = new double[row][col];
            for (int i = 0; i < row; ++i) {
                expRow = (Expression[])exps.get(i);
                for (int j = 0; j < col; ++j) {
                    val[i][j] = expRow[j] instanceof Expression.FloatExp ? ((Expression.FloatExp)expRow[j]).val : (double)((Expression.IntegerExp)expRow[j]).val;
                }
            }
            return new Expression.FloatMatrixExp(line, lastLine, val);
        }
        if (!isVar) {
            return new Expression.MatrixExp(line, lastLine, (Expression[][])exps.toArray((T[])new Expression[exps.size()][]));
        }
        Expression.NameExp[][] names = new Expression.NameExp[row][col];
        for (int i = 0; i < row; ++i) {
            expRow = (Expression[])exps.get(i);
            for (int j = 0; j < col; ++j) {
                names[i][j] = (Expression.NameExp)expRow[j];
            }
        }
        return new Expression.NameMatrixExp(line, lastLine, names);
    }

    private static boolean checkInt(Expression[] exps) {
        for (Expression exp : exps) {
            if (exp instanceof Expression.IntegerExp) continue;
            return true;
        }
        return false;
    }

    private static boolean checkFloat(Expression[] exps) {
        for (Expression exp : exps) {
            if (exp instanceof Expression.FloatExp || exp instanceof Expression.IntegerExp) continue;
            return true;
        }
        return false;
    }

    private static boolean checkVar(Expression[] exps) {
        for (Expression exp : exps) {
            if (exp instanceof Expression.NameExp) continue;
            return true;
        }
        return false;
    }

    private static Expression parseExp8(Lexer lexer) {
        Expression exp = Parser.parseExp7(lexer);
        if (lexer.peekToken().enumToken == EnumToken.QUESTION) {
            Token qToken = lexer.nextToken();
            Expression trueExp = Parser.parseExp7(lexer);
            lexer.nextToken(EnumToken.COLON);
            Expression falseExp = Parser.parseExp8(lexer);
            exp = Optimize.optimizeTernary(new Expression.TernaryExp(qToken.line, exp, trueExp, falseExp));
        }
        return exp;
    }

    private static Expression parseExp7(Lexer lexer) {
        Expression exp = Parser.parseExp6(lexer);
        while (lexer.peekToken().enumToken == EnumToken.OR) {
            Token token = lexer.nextToken();
            exp = Optimize.optimizeLogicalOr(new Expression.BinopExp(token.line, token.enumToken, exp, Parser.parseExp6(lexer)));
        }
        return exp;
    }

    private static Expression parseExp6(Lexer lexer) {
        Expression exp = Parser.parseExp5(lexer);
        while (lexer.peekToken().enumToken == EnumToken.AND) {
            Token token = lexer.nextToken();
            exp = Optimize.optimizeLogicalAnd(new Expression.BinopExp(token.line, token.enumToken, exp, Parser.parseExp5(lexer)));
        }
        return exp;
    }

    private static Expression parseExp5(Lexer lexer) {
        Expression exp = Parser.parseExp4(lexer);
        while (Parser.isExp5(lexer.peekToken())) {
            Token token = lexer.nextToken();
            exp = Optimize.optimizeArithBinaryOp(new Expression.BinopExp(token.line, token.enumToken, exp, Parser.parseExp4(lexer)));
        }
        return exp;
    }

    private static Expression parseExp4(Lexer lexer) {
        Expression exp = Parser.parseExp3(lexer);
        while (Parser.isExp4(lexer.peekToken())) {
            Token token = lexer.nextToken();
            exp = Optimize.optimizeArithBinaryOp(new Expression.BinopExp(token.line, token.enumToken, exp, Parser.parseExp3(lexer)));
        }
        return exp;
    }

    private static Expression parseExp3(Lexer lexer) {
        Expression exp = Parser.parseExp2(lexer);
        while (Parser.isExp3(lexer.peekToken())) {
            Token token = lexer.nextToken();
            exp = Optimize.optimizeArithBinaryOp(new Expression.BinopExp(token.line, token.enumToken, exp, Parser.parseExp2(lexer)));
        }
        return exp;
    }

    private static Expression parseExp2(Lexer lexer) {
        if (Parser.isExp2(lexer.peekToken())) {
            Token token = lexer.nextToken();
            return Optimize.optimizeUnaryOp(new Expression.UnopExp(token.line, token.enumToken, Parser.parseExp2(lexer)));
        }
        return Parser.parseExp1(lexer);
    }

    private static Expression parseExp1(Lexer lexer) {
        Expression exp = Parser.parseExp0(lexer);
        if (lexer.peekToken().enumToken == EnumToken.POW) {
            Token token = lexer.nextToken();
            exp = Optimize.optimizeArithBinaryOp(new Expression.BinopExp(token.line, token.enumToken, exp, Parser.parseExp2(lexer)));
        }
        return exp;
    }

    private static Expression parseExp0(Lexer lexer) {
        return switch (lexer.peekToken().enumToken) {
            case EnumToken.LPAREN, EnumToken.IDENTIFIER -> Parser.parseAssignOrFunctionCallExp(lexer);
            case EnumToken.NUMBER -> Parser.parseNumberExp(lexer);
            default -> throw new RuntimeException("need matrix, function call, assign expression, var, number");
        };
    }

    private static Expression parseNumberExp(Lexer lexer) {
        Token token = lexer.nextToken(EnumToken.NUMBER);
        return token.token.contains(".") ? new Expression.FloatExp(token.line, Float.parseFloat(token.token)) : new Expression.IntegerExp(token.line, Integer.parseInt(token.token));
    }

    private static boolean isEnd(Token token) {
        return token.enumToken == EnumToken.EOF || token.enumToken == EnumToken.RPAREN;
    }

    private static boolean isExp5(Token token) {
        return switch (token.enumToken) {
            case EnumToken.LT, EnumToken.LE, EnumToken.GT, EnumToken.GE, EnumToken.EQ, EnumToken.NEQ -> true;
            default -> false;
        };
    }

    private static boolean isExp4(Token token) {
        return switch (token.enumToken) {
            case EnumToken.ADD, EnumToken.MINUS, EnumToken.SUB -> true;
            default -> false;
        };
    }

    private static boolean isExp3(Token token) {
        return switch (token.enumToken) {
            case EnumToken.MUL, EnumToken.DIV, EnumToken.MOD -> true;
            default -> false;
        };
    }

    private static boolean isExp2(Token token) {
        return switch (token.enumToken) {
            case EnumToken.MINUS, EnumToken.NEG, EnumToken.NOT -> true;
            default -> false;
        };
    }
}

