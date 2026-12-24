package com.arkaa.document.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.document.adapter.PdfRenderer;
import com.arkaa.document.application.DocumentService.Published;
import com.arkaa.document.application.DocumentService.Snapshot;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class DefaultTemplatesTest {
  private static final URI VERIFY =
      URI.create("https://example.test/api/document/v1/verifications/abcdefghijklmnopqrst");

  @Test
  void shipsTheCardOnCr80AndTheSlipOnA5ForTheFacility() {
    var facility = UUID.randomUUID();
    var templates = DefaultTemplates.all().stream().map(d -> d.forFacility(facility)).toList();
    assertEquals(
        List.of("PATIENT_CARD:CR80", "PATIENT_REG_SLIP:A5"),
        templates.stream().map(t -> t.code() + ":" + t.paper()).toList());
    templates.forEach(t -> {
      assertEquals(facility, t.facility());
      assertEquals("PAT", t.module());
      assertEquals(DefaultTemplates.VERSION, t.version());
    });
  }

  @Test
  void printsTheCardOnOneCr80PageWithBarcodeAndVerificationCode() throws Exception {
    var fields =
        Map.of(
            "patientName", "Imran Shaikh",
            "uhid", "100322",
            "ageSex", "58 Y / Male",
            "mobile", "99XXXXXX43");
    try (var pdf = render("PATIENT_CARD", fields, "100322/CARD/0")) {
      assertEquals(1, pdf.getNumberOfPages());
      var box = pdf.getPage(0).getMediaBox();
      assertEquals(85.6 / 25.4 * 72, box.getWidth(), 1.0);
      assertEquals(54 / 25.4 * 72, box.getHeight(), 1.0);
      var text = new PDFTextStripper().getText(pdf);
      for (var expected :
          List.of(
              "City Care Hospital, Pune", "Imran Shaikh", "100322", "58 Y / Male", "99XXXXXX43")) {
        assertTrue(text.contains(expected), expected);
      }
      assertEquals("100322", decode(pdf, BarcodeFormat.CODE_128));
      assertEquals(VERIFY.toString(), decode(pdf, BarcodeFormat.QR_CODE));
    }
  }

  @Test
  void printsTheSlipWithMaskedIdentityNumbersOnOnePage() throws Exception {
    var fields =
        Map.of(
            "patientName", "Imran Shaikh",
            "uhid", "100322",
            "aadhaar", "XXXX XXXX 0124",
            "abha", "XX-XXXX-XXXX-9012");
    try (var pdf = render("PATIENT_REG_SLIP", fields, "100322/SLIP/0")) {
      assertEquals(1, pdf.getNumberOfPages());
      var text = new PDFTextStripper().getText(pdf);
      assertTrue(text.contains("XXXX XXXX 0124"));
      assertTrue(text.contains("XX-XXXX-XXXX-9012"));
      assertTrue(text.contains("City Care Hospital, Pune"));
      assertEquals("100322", decode(pdf, BarcodeFormat.CODE_128));
    }
  }

  @Test
  void aReprintedCardShowsItsReprintNumberAndAFirstIssueDoesNot() throws Exception {
    var fields = Map.of("patientName", "Imran Shaikh", "uhid", "100322", "reprint", "REPRINT 1");
    try (var pdf = render("PATIENT_CARD", fields, "100322/CARD/1")) {
      assertEquals(1, pdf.getNumberOfPages());
      assertTrue(new PDFTextStripper().getText(pdf).contains("REPRINT 1"));
    }
    try (var pdf = render("PATIENT_CARD", Map.of("patientName", "A B", "uhid", "1"), "1/CARD/0")) {
      assertFalse(new PDFTextStripper().getText(pdf).contains("REPRINT"));
    }
  }

  @Test
  void aReprintedSlipShowsItsReprintNumber() throws Exception {
    var fields = Map.of("patientName", "Imran Shaikh", "uhid", "100322", "reprint", "REPRINT 2");
    try (var pdf = render("PATIENT_REG_SLIP", fields, "100322/SLIP/2")) {
      assertTrue(new PDFTextStripper().getText(pdf).contains("REPRINT 2"));
    }
  }

  private static PDDocument render(String code, Map<String, String> fields, String number)
      throws Exception {
    var shipped =
        DefaultTemplates.all().stream()
            .filter(d -> d.code().equals(code))
            .findFirst()
            .orElseThrow();
    var template =
        new Published(UUID.randomUUID(), code, 1, shipped.html(), shipped.css(), shipped.paper());
    var snapshot =
        new Snapshot(
            "PATIENT", UUID.randomUUID(), null, number, "City Care Hospital, Pune", fields);
    return Loader.loadPDF(
        new PdfRenderer().render(template, DocumentService.printed(snapshot), VERIFY));
  }

  private static String decode(PDDocument pdf, BarcodeFormat format) throws Exception {
    var page = new PDFRenderer(pdf).renderImageWithDPI(0, 300);
    var bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(page)));
    var hints =
        Map.of(
            DecodeHintType.POSSIBLE_FORMATS,
            List.of(format),
            DecodeHintType.TRY_HARDER,
            Boolean.TRUE);
    return new MultiFormatReader().decode(bitmap, hints).getText();
  }
}
