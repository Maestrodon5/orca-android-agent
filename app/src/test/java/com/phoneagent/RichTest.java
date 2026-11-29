package com.phoneagent;

import static org.junit.Assert.*;

import org.junit.Test;

public class RichTest {
    private static String n(String s) { return Rich.normalize(s); }

    @Test public void delimiters() {
        assertTrue(n("Euler: \\(e^{i\\pi}+1=0\\) done").contains("$$e^{i\\pi}+1=0$$"));
        assertTrue(n("so $x^2$ grows").contains("$$x^2$$"));
        String blk = n("Area:\n\\[ A = \\pi r^2 \\]\nok");
        assertTrue(blk.contains("\n$$\nA = \\pi r^2\n$$\n"));
        assertTrue(n("$$\\int_0^1 x\\,dx$$").contains("\n$$\n\\int_0^1 x\\,dx\n$$\n"));
        assertTrue(n("inline $$a+b$$ here").contains("inline $$a+b$$ here"));
    }
    @Test public void environments() {
        String a = n("\\begin{align} a &= b \\\\ c &= d \\end{align}");
        assertTrue(a, a.contains("\\begin{aligned}") && a.contains("$$\n"));
        String e = n("\\begin{equation*} E = mc^2 \\end{equation*}");
        assertTrue(e, e.contains("$$\nE = mc^2\n$$"));
        String m = n("Matrix: \\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}");
        assertTrue(m, m.contains("$$\n\\begin{pmatrix}"));
        String f = n("```latex\n\\frac{a}{b}\n```");
        assertTrue(f, f.contains("$$\n\\frac{a}{b}\n$$"));
    }
    @Test public void leavesThingsAlone() {
        assertFalse(n("It costs $5 and $10 later").contains("$$"));
        assertTrue(n("It costs $5 and $10 later").contains("\\$5 and \\$10"));   // escaped: shown as text, never math
        assertFalse(n("Price: $20.").contains("$$"));
        String code = "Use `$x$` literally\n```js\nconst a = $b$;\n```";
        assertEquals(code, n(code));                              // code is never touched
    }
    @Test public void repairsEscapes() {
        String s = n("value \\\\(x+1\\\\) end");
        assertTrue(s, s.contains("$$x+1$$"));
        assertTrue(n("line1\\nline2").contains("line1\nline2"));
    }
    @Test public void codeBlocks() {
        java.util.List<String> b = Rich.codeBlocks("Try:\n```python\nprint('$x$')\n```\nthen\n~~~\nls -la\n~~~\nand ```inline``` text");
        assertEquals(2, b.size());
        assertEquals("print('$x$')", b.get(0));              // code is copied exactly, math signs untouched
        assertEquals("ls -la", b.get(1));
        assertEquals(1, Rich.codeBlocks("```latex\n\\frac{a}{b}\n```\n```js\nx()\n```").size());   // math fences stay math
        assertEquals("a = 1\nb = 2", Rich.codeBlocks("Unclosed:\n```py\na = 1\nb = 2").get(0));     // model stopped mid-block
        assertEquals("  indented\n\n  kept", Rich.codeBlocks("````\n  indented\n\n  kept\n````").get(0));
        assertEquals("x", Rich.codeBlocks("one line\\n```\\nx\\n```").get(0));                    // literal \n repaired
    }
    @Test public void plainForSpeech() {
        String p = Rich.plain("**Answer:** $\\frac{1}{2}$ of it");
        assertFalse(p.contains("*"));
        assertTrue(p, p.contains("1 over 2"));
    }
}
