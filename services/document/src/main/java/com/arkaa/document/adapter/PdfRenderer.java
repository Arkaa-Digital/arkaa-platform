package com.arkaa.document.adapter;

import com.arkaa.document.application.DocumentService.Published;
import com.arkaa.document.application.DocumentService.Renderer;
import com.github.jknack.handlebars.Handlebars;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.oned.Code128Writer;
import com.google.zxing.qrcode.QRCodeWriter;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceType;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.DataNode;

/**
 * Renders a published template to PDF. An image marked {@code data-code128="field"} becomes a Code
 * 128 barcode of that field (PAT-101 card UHID); it is left out when the field is missing or not
 * printable ASCII of at most 40 characters. Only the generated images are loaded.
 */
public final class PdfRenderer implements Renderer {
  private static final Pattern BARCODE_TEXT = Pattern.compile("[ -~]{1,40}");
  private static final Map<String, String> SIZES =
      Map.of(
          "A4",
          "210mm 297mm",
          "A5",
          "148mm 210mm",
          "A6",
          "105mm 148mm",
          "CR80",
          "85.6mm 54mm",
          "THERMAL_80",
          "80mm 297mm",
          "THERMAL_58",
          "58mm 297mm",
          "LABEL_50x25",
          "50mm 25mm",
          "WRISTBAND",
          "250mm 25mm");

  @Override
  public byte[] render(Published template, Map<String, String> fields, URI verification) {
    try (var output = new ByteArrayOutputStream()) {
      var document = Jsoup.parse(new Handlebars().compileInline(template.html()).apply(fields));
      document
          .head()
          .appendElement("style")
          .appendChild(
              new DataNode(
                  (template.css() == null ? "" : template.css())
                      + "\n@page { size: "
                      + SIZES.get(template.paper())
                      + "; }"));
      var qr = qr(verification);
      var images = new HashSet<String>();
      images.add(qr);
      for (var barcode : document.select("img[data-code128]")) {
        var value = fields.get(barcode.attr("data-code128"));
        if (value == null || !BARCODE_TEXT.matcher(value).matches()) {
          barcode.remove();
          continue;
        }
        var src = png(new Code128Writer().encode(value, BarcodeFormat.CODE_128, 360, 80));
        images.add(src);
        barcode.attr("src", src);
      }
      document.body().appendElement("img").attr("src", qr).attr("width", "72").attr("height", "72");
      var builder = new PdfRendererBuilder();
      for (var priority : ExternalResourceControlPriority.values()) {
        builder.useExternalResourceAccessControl(
            (uri, type) -> type == ExternalResourceType.IMAGE_RASTER && images.contains(uri),
            priority);
      }
      builder.withW3cDocument(new W3CDom().fromJsoup(document), null).toStream(output).run();
      return output.toByteArray();
    } catch (IOException failure) {
      throw new UncheckedIOException("Unable to render document", failure);
    } catch (WriterException failure) {
      throw new IllegalArgumentException("Unable to encode verification URL", failure);
    }
  }

  private static String qr(URI verification) throws IOException, WriterException {
    return png(
        new QRCodeWriter().encode(verification.toASCIIString(), BarcodeFormat.QR_CODE, 216, 216));
  }

  private static String png(BitMatrix matrix) throws IOException {
    var output = new ByteArrayOutputStream();
    MatrixToImageWriter.writeToStream(matrix, "png", output);
    return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
  }
}
