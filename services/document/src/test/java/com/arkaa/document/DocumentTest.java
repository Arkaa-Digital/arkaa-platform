package com.arkaa.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.document.adapter.PdfRenderer;
import com.arkaa.document.application.DocumentService.Published;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class DocumentTest {
  private static final Map<String, String> UHID = Map.of("uhid", "100322");

  @Test
  void printsRegistrationCardWithScannableVerificationUrl() throws Exception {
    var url = URI.create("https://example.test/api/document/v1/verifications/abcdefghijklmnopqrst");
    var bytes =
        new PdfRenderer()
            .render(
                new Published(null, "CARD", 1, "<h1>Registration</h1><p>{{name}}</p>", "", "A5"),
                Map.of("name", "Sample <b>Patient</b>"),
                url);

    try (var pdf = Loader.loadPDF(bytes)) {
      assertEquals(
          "Registration\nSample <b>Patient</b>", new PDFTextStripper().getText(pdf).strip());
      assertTrue(pdf.getPage(0).getMediaBox().getWidth() < 430);
      var page = new PDFRenderer(pdf).renderImageWithDPI(0, 144);
      var bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(page)));
      assertEquals(url.toString(), new QRCodeReader().decode(bitmap).getText());
    }
  }

  @Test
  void printsTheRegistrationCardAtCr80AndTheSecondCardOnA6() throws Exception {
    var url = URI.create("https://example.test/api/document/v1/verifications/abcdefghijklmnopqrst");
    var card =
        new PdfRenderer()
            .render(new Published(null, "CARD", 1, "<p>{{uhid}}</p>", "", "CR80"), UHID, url);
    try (var pdf = Loader.loadPDF(card)) {
      var box = pdf.getPage(0).getMediaBox();
      assertEquals(85.6 / 25.4 * 72, box.getWidth(), 1.0);
      assertEquals(54 / 25.4 * 72, box.getHeight(), 1.0);
    }
    var paper =
        new PdfRenderer()
            .render(new Published(null, "CARD", 1, "<p>{{uhid}}</p>", "", "A6"), UHID, url);
    try (var pdf = Loader.loadPDF(paper)) {
      var box = pdf.getPage(0).getMediaBox();
      assertEquals(105 / 25.4 * 72, box.getWidth(), 1.0);
      assertEquals(148 / 25.4 * 72, box.getHeight(), 1.0);
    }
  }

  @Test
  void printsTheUhidAsAScannableCode128BarcodeAndLeavesOutAnUnknownField() throws Exception {
    var url = URI.create("https://example.test/api/document/v1/verifications/abcdefghijklmnopqrst");
    var html =
        "<p>{{uhid}}</p><img data-code128=\"uhid\" width=\"200\" height=\"40\" />"
            + "<img data-code128=\"missing\" src=\"https://example.test/x.png\" />";
    var bytes = new PdfRenderer().render(new Published(null, "CARD", 1, html, "", "A5"), UHID, url);
    try (var pdf = Loader.loadPDF(bytes)) {
      var page = new PDFRenderer(pdf).renderImageWithDPI(0, 200);
      var bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(page)));
      var hints =
          Map.of(
              DecodeHintType.POSSIBLE_FORMATS,
              List.of(BarcodeFormat.CODE_128),
              DecodeHintType.TRY_HARDER,
              Boolean.TRUE);
      assertEquals("100322", new MultiFormatReader().decode(bitmap, hints).getText());
      int images = 0;
      for (var ignored : pdf.getPage(0).getResources().getXObjectNames()) {
        images++;
      }
      assertEquals(2, images);
    }
  }
}
