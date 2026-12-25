package com.arkaa.patient.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * PAT-101: the fields printed on the registration card (AC-PAT1-01) and slip (AC-PAT1-03). The
 * document service prints fields as given, so every identifier is masked here and anything not in
 * its expected masked form is left out rather than printed. The card never carries Aadhaar or ABHA.
 */
public final class RegistrationDocumentFields {
  private static final Pattern MASKED_MOBILE = Pattern.compile("\\d{2}X{6}\\d{2}");
  private static final Pattern MASKED_AADHAAR = Pattern.compile("XXXX XXXX \\d{4}");
  private static final Pattern ABHA = Pattern.compile("(\\d{2})-?(\\d{4})-?(\\d{4})-?(\\d{4})");
  private static final Pattern MASKED_ABHA = Pattern.compile("XX-XXXX-XXXX-(\\d{4})");
  private static final Map<String, String> SEX =
      Map.of("MALE", "Male", "FEMALE", "Female", "OTHER", "Other");

  /**
   * What the patient service knows of the patient: the mobile and Aadhaar already masked by the
   * store; the ABHA number masked here unless already masked.
   */
  public record Patient(
      String uhid,
      String name,
      Integer age,
      boolean ageEstimated,
      String gender,
      String maskedMobile,
      String maskedAadhaar,
      String abhaNumber) {
    public Patient {
      if (uhid == null || uhid.isBlank() || name == null || name.isBlank()) {
        throw new IllegalArgumentException("A printed document needs the UHID and the name");
      }
    }

    @Override
    public String toString() {
      return "Patient[redacted]";
    }
  }

  private RegistrationDocumentFields() {}

  public static Map<String, String> of(String type, Patient patient) {
    return of(type, patient, 0);
  }

  /** As {@link #of(String, Patient)}; a reprint also prints {@code REPRINT n} (AC-PAT1-04). */
  public static Map<String, String> of(String type, Patient patient, int reprintNo) {
    if (reprintNo < 0) {
      throw new IllegalArgumentException("The reprint number is never negative");
    }
    if (!"PATIENT_CARD".equals(type) && !"PATIENT_REG_SLIP".equals(type)) {
      throw new IllegalArgumentException("Unknown document type");
    }
    var fields = new LinkedHashMap<String, String>();
    fields.put("patientName", patient.name().strip());
    fields.put("uhid", patient.uhid().strip());
    put(fields, "ageSex", ageSex(patient));
    put(fields, "mobile", matching(MASKED_MOBILE, patient.maskedMobile()));
    if ("PATIENT_REG_SLIP".equals(type)) {
      put(fields, "aadhaar", matching(MASKED_AADHAAR, patient.maskedAadhaar()));
      put(fields, "abha", maskAbha(patient.abhaNumber()));
    }
    if (reprintNo > 0) {
      fields.put("reprint", "REPRINT " + reprintNo);
    }
    return Map.copyOf(fields);
  }

  static String maskAbha(String abha) {
    if (abha == null) {
      return null;
    }
    var masked = MASKED_ABHA.matcher(abha.strip());
    if (masked.matches()) {
      return "XX-XXXX-XXXX-" + masked.group(1);
    }
    var matcher = ABHA.matcher(abha.strip());
    return matcher.matches() ? "XX-XXXX-XXXX-" + matcher.group(4) : null;
  }

  private static String ageSex(Patient patient) {
    String sex = patient.gender() == null ? null : SEX.get(patient.gender());
    String age =
        patient.age() == null || patient.age() < 0
            ? null
            : patient.age() + " Y" + (patient.ageEstimated() ? " (est.)" : "");
    if (age != null && sex != null) {
      return age + " / " + sex;
    }
    return age != null ? age : sex;
  }

  private static String matching(Pattern pattern, String value) {
    return value != null && pattern.matcher(value).matches() ? value : null;
  }

  private static void put(Map<String, String> fields, String key, String value) {
    if (value != null) {
      fields.put(key, value);
    }
  }
}
