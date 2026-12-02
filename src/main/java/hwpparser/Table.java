package hwpparser;

import java.util.ArrayList;
import java.util.List;

/**
 * 표 하나. JSON: {"type": "table", "rows": 행 수, "cols": 열 수, "cells": [칸...]}
 * 칸은 파일에 적힌 순서대로이고, 병합된 칸은 하나만 있다(rs/cs로 몇 칸을 차지하는지).
 */
public final class Table implements Block {

    public final int rows;
    public final int cols;
    public final List<Cell> cells = new ArrayList<>();

    public Table(int rows, int cols) {
        this.rows = rows;
        this.cols = cols;
    }

    @Override
    public void writeJson(Json.Writer w) {
        w.beginObject().name("type").value("table").name("rows").value(rows).name("cols").value(cols).name("cells").beginArray();
        for (Cell c : cells) {
            c.writeJson(w);
        }
        w.endArray().endObject();
    }
}
