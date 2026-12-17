package com.bankflow.banking.application.statement.render;

import com.bankflow.banking.application.statement.model.StatementData;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Relevé au format PDF avec OpenPDF : en-tête BankFlow, IBAN du compte et période. */
@Component
public class StatementPdfRenderer {

    private static final Font TITLE = new Font(Font.HELVETICA, 16, Font.BOLD);
    private static final Font SUBTITLE = new Font(Font.HELVETICA, 10);
    private static final Font HEADER_CELL = new Font(Font.HELVETICA, 9, Font.BOLD);
    private static final Font BODY_CELL = new Font(Font.HELVETICA, 9);

    public byte[] render(StatementData data) {
        var out = new ByteArrayOutputStream();
        var document = new Document(PageSize.A4, 36, 36, 36, 36);
        try {
            PdfWriter.getInstance(document, out);
            document.open();
            document.add(new Paragraph("BankFlow", TITLE));
            document.add(new Paragraph("Relevé de compte", SUBTITLE));
            document.add(new Paragraph("IBAN : " + data.iban(), SUBTITLE));
            document.add(
                    new Paragraph(
                            "Période : du "
                                    + formatDate(data.from())
                                    + " au "
                                    + formatDate(data.to()),
                            SUBTITLE));
            document.add(new Paragraph(" "));
            document.add(createTable(data));
            document.close();
            return out.toByteArray();
        } catch (Exception exception) {
            throw new IllegalStateException("Échec de la génération du relevé PDF.", exception);
        }
    }

    /** Date au format français : jour/mois/année. */
    private static String formatDate(LocalDate date) {
        return String.format(
                "%02d/%02d/%04d", date.getDayOfMonth(), date.getMonthValue(), date.getYear());
    }

    private static Element createTable(StatementData data) {
        var table = new PdfPTable(new float[] {1.1f, 1.4f, 3.2f, 1.4f, 1.4f});
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        for (var header : new String[] {"Date", "Type", "Libellé", "Montant", "Solde après"}) {
            table.addCell(cell(header, HEADER_CELL, Color.LIGHT_GRAY));
        }
        for (var line : data.lines()) {
            table.addCell(cell(line.date(), BODY_CELL, null));
            table.addCell(cell(line.type(), BODY_CELL, null));
            table.addCell(cell(line.label(), BODY_CELL, null));
            table.addCell(cell(line.amount(), BODY_CELL, null));
            table.addCell(cell(line.balanceAfter(), BODY_CELL, null));
        }
        return table;
    }

    private static PdfPCell cell(String text, Font font, Color background) {
        var cell = new PdfPCell(new Phrase(text == null ? "" : text, font));
        cell.setBackgroundColor(background);
        cell.setPadding(4);
        return cell;
    }
}
