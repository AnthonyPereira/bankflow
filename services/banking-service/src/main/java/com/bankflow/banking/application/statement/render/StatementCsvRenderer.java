package com.bankflow.banking.application.statement.render;

import com.bankflow.banking.application.statement.model.StatementData;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;

/**
 * Relevé au format CSV : UTF-8 avec BOM, séparateur point-virgule, échappement RFC 4180 et
 * neutralisation de l'injection de formule sur le libellé.
 */
@Component
public class StatementCsvRenderer {

    /** Caractères qui font d'une cellule une formule à l'ouverture dans un tableur. */
    private static final String FORMULA_PREFIXES = "=+-@\t\r";

    public byte[] render(StatementData data) {
        var out = new ByteArrayOutputStream();
        try {
            out.write(0xEF);
            out.write(0xBB);
            out.write(0xBF);
            var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            writer.write("date;type;libellé;montant;solde après");
            writer.write("\r\n");
            for (var line : data.lines()) {
                writer.write(line.date());
                writer.write(';');
                writer.write(escape(line.type()));
                writer.write(';');
                writer.write(escape(line.label()));
                writer.write(';');
                writer.write(escape(line.amount()));
                writer.write(';');
                writer.write(escape(line.balanceAfter()));
                writer.write("\r\n");
            }
            writer.flush();
            return out.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** Neutralise une formule puis applique l'échappement RFC 4180 si nécessaire. */
    private static String escape(String value) {
        var safe =
                value != null && !value.isEmpty() && FORMULA_PREFIXES.indexOf(value.charAt(0)) >= 0
                        ? "'" + value
                        : value;
        boolean quotes =
                safe != null
                        && (safe.indexOf(';') >= 0
                                || safe.indexOf('"') >= 0
                                || safe.indexOf('\n') >= 0
                                || safe.indexOf('\r') >= 0);
        return quotes ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }
}
