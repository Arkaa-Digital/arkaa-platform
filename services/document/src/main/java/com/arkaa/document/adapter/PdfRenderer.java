package com.arkaa.document.adapter;

import com.arkaa.document.application.DocumentService.Published;
import com.arkaa.document.application.DocumentService.Renderer;
import com.github.jknack.handlebars.Handlebars;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.qrcode.QRCodeWriter;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceType;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Base64;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.DataNode;

public final class PdfRenderer implements Renderer {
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
      document.body().appendElement("img").attr("src", qr).attr("width", "72").attr("height", "72");
      var builder = new PdfRendererBuilder();
      for (var priority : ExternalResourceControlPriority.values()) {
        builder.useExternalResourceAccessControl(
            (uri, type) -> type == ExternalResourceType.IMAGE_RASTER && qr.equals(uri), priority);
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
    var matrix =
        new QRCodeWriter().encode(verification.toASCIIString(), BarcodeFormat.QR_CODE, 216, 216);
    var output = new ByteArrayOutputStream();
    MatrixToImageWriter.writeToStream(matrix, "png", output);
    return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
  }
}
