package com.arkaa.patient.domain;

public final class AadhaarChecksum {
  private static final String[] PRODUCT = {
    "0123456789", "1234067895", "2340178956", "3401289567", "4012395678",
    "5987604321", "6598710432", "7659821043", "8765932104", "9876543210"
  };
  private static final String[] PERMUTATION = {
    "0123456789", "1576283094", "5803796142", "8916043527",
    "9453126870", "4286573901", "2793806415", "7046913258"
  };

  private AadhaarChecksum() {}

  public static boolean valid(String number) {
    if (number == null || number.length() != 12) {
      return false;
    }
    int checksum = 0;
    for (int position = 0; position < number.length(); position++) {
      int digit = number.charAt(number.length() - 1 - position) - '0';
      if (digit < 0 || digit > 9) {
        return false;
      }
      int permuted = PERMUTATION[position % PERMUTATION.length].charAt(digit) - '0';
      checksum = PRODUCT[checksum].charAt(permuted) - '0';
    }
    return checksum == 0;
  }
}
