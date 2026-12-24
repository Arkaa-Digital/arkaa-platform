package com.arkaa.patient.adapter.out.document;

import com.arkaa.patient.adapter.out.document.DocumentServiceClient.Request;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotFound;
import com.arkaa.patient.application.RegistrationDocuments.Rendered;
import com.arkaa.patient.application.RegistrationDocuments.Renderer;
import com.arkaa.patient.domain.RegistrationDocumentFields;
import com.arkaa.patient.domain.RegistrationDocumentFields.Patient;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * PAT-101: renders a registration card or slip through the document service. Only the masked fields
 * of {@link RegistrationDocumentFields} are sent. The hospital name is the caller's selected
 * facility; without a known name nothing is rendered, so nothing is recorded.
 */
public final class DocumentRenderer implements Renderer {
  /** The printable view of a patient the caller may see; empty otherwise. */
  @FunctionalInterface
  public interface Patients {
    Optional<Patient> printable(Context c, UUID patient);
  }

  /** The display name of a facility of the tenant; empty when not known. */
  @FunctionalInterface
  public interface Facilities {
    Optional<String> name(UUID tenant, UUID facility);
  }

  /** The document service call, {@link DocumentServiceClient#generate}. */
  @FunctionalInterface
  public interface Generator {
    Rendered generate(UUID tenant, UUID facility, UUID idempotencyKey, Request request);
  }

  static final String LANGUAGE = "en";
  static final String ENTITY_TYPE = "PATIENT";

  private final Patients patients;
  private final Facilities facilities;
  private final Generator generator;

  public DocumentRenderer(Patients patients, Facilities facilities, Generator generator) {
    this.patients = Objects.requireNonNull(patients, "patients");
    this.facilities = Objects.requireNonNull(facilities, "facilities");
    this.generator = Objects.requireNonNull(generator, "generator");
  }

  @Override
  public Rendered render(Context c, UUID patient, String type, int reprintNo) {
    var printable = patients.printable(c, patient).orElseThrow(PatientNotFound::new);
    var fields = RegistrationDocumentFields.of(type, printable, reprintNo);
    var hospital =
        facilities
            .name(c.tenant(), c.facility())
            .map(String::strip)
            .filter(name -> !name.isEmpty())
            .orElseThrow(DocumentServiceUnavailable::new);
    var request =
        new Request(
            type,
            LANGUAGE,
            ENTITY_TYPE,
            patient,
            patient,
            documentNumber(printable.uhid(), type, reprintNo),
            hospital,
            fields);
    return generator.generate(c.tenant(), c.facility(), c.key(), request);
  }

  static String documentNumber(String uhid, String type, int reprintNo) {
    String kind = "PATIENT_CARD".equals(type) ? "CARD" : "SLIP";
    return uhid.strip() + "/" + kind + "/" + reprintNo;
  }
}
