package com.fongmi.android.tv.reader.source;

import io.legado.app.data.entities.Book;
import io.legado.app.data.entities.BookSource;

public final class LegadoMapper {
    private LegadoMapper() {}

    public static BookSource source(LegadoSource source) {
        return LegadoSourceMapperKt.toBookSource(source);
    }

    public static Book book(LegadoSource source, String name, String author, String bookUrl) {
        return LegadoSourceMapperKt.toBook(source, name, author, bookUrl);
    }
}
