package org.leng.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExportControllerCsvTest {

    @Test
    void neutralizesFormulaCells() {
        assertEquals("'=cmd|' /C calc'!A0", ExportController.csv("=cmd|' /C calc'!A0"));
        assertEquals("'+1", ExportController.csv("+1"));
        assertEquals("'-1", ExportController.csv("-1"));
        assertEquals("'@SUM(A1)", ExportController.csv("@SUM(A1)"));
        assertEquals("\"'=1,2\"", ExportController.csv("=1,2"));
    }

    @Test
    void keepsPlainCellsReadable() {
        assertEquals("Steve", ExportController.csv("Steve"));
        assertEquals("", ExportController.csv(null));
        assertEquals("\"a,b\"", ExportController.csv("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", ExportController.csv("say \"hi\""));
    }
}
