// Copyright (C) 2026 GerritForge, Inc.
//
// Licensed under the BSL 1.1 (the "License");
// you may not use this file except in compliance with the License.
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.gerritforge.gerrit.plugins.bsl;

import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.BSL_PLUGIN_NAME;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.BSL_PLUGIN_NAME_OTHER;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.INSTANT_AFTER_X509_VALIDITY_PERIOD;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.INSTANT_WITHIN_X509_VALIDITY_PERIOD;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_HOST;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.X509_LICENSE_FILE_CERTIFICATE_SIGNED_BY_ANOTHER_CA;
import static com.google.common.truth.Truth.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class X509LicenseCheckTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void certificateAccepted_validIssuedByTrustAnchor() throws IOException {
    StringBuilder errors = new StringBuilder();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::append)
            .pluginsWithValidLicense();
    assertThat(plugins).containsExactly(BSL_PLUGIN_NAME);
    assertThat(errors.toString()).isEmpty();
  }

  @Test
  public void certificateRejected_validIssuedByTrustAnchorOnTheWrongHostname() throws IOException {
    StringBuilder errors = new StringBuilder();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> "http://wrong-hostname/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::append)
            .pluginsWithValidLicense();
    assertThat(plugins).isEmpty();
    assertThat(errors.toString())
        .isEqualTo(X509LicenseCheck.LICENSED_BSL_PLUGINS_NOT_MATCHING_CERT_CN_MSG);
  }

  @Test
  public void certificateRejected_validIssuedByTrustAnchorOnMissingCanonicalWebUrl()
      throws IOException {
    StringBuilder errors = new StringBuilder();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> null,
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::append)
            .pluginsWithValidLicense();
    assertThat(plugins).isEmpty();
    assertThat(errors.toString())
        .isEqualTo(X509LicenseCheck.LICENSED_BSL_PLUGINS_EMPTY_CANONICAL_WEB_URL);
  }

  @Test
  public void certificateAccepted_twoCertsValidIssuedByTrustAnchor() throws IOException {
    StringBuilder errors = new StringBuilder();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(
                    X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::append)
            .pluginsWithValidLicense();
    assertThat(plugins).containsExactly(BSL_PLUGIN_NAME, BSL_PLUGIN_NAME_OTHER);
    assertThat(errors.toString()).isEmpty();
  }

  @Test
  public void certificateRejected_expiredIssuedByTrustAnchor() throws IOException {
    StringBuilder errors = new StringBuilder();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> "http://localhost/",
                () -> INSTANT_AFTER_X509_VALIDITY_PERIOD,
                errors::append)
            .pluginsWithValidLicense();
    assertThat(plugins).isEmpty();
    assertThat(errors.toString())
        .isEqualTo(X509LicenseCheck.LICENSED_BSL_PLUGINS_OUTSIDE_VALIDITY_PERIOD_MSG);
  }

  @Test
  public void certificateAccepted_mixOfValidAndInvalidCertificates() throws IOException {
    List<String> errors = new ArrayList<>();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(
                    X509_LICENSE_FILE_CERTIFICATE_SIGNED_BY_ANOTHER_CA,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_HOST,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::add)
            .pluginsWithValidLicense();
    assertThat(plugins).containsExactly(BSL_PLUGIN_NAME);
    assertThat(errors)
        .containsExactly(
            X509LicenseCheck.LICENSED_BSL_PLUGINS_CERT_NOT_VALID_MSG,
            X509LicenseCheck.LICENSED_BSL_PLUGINS_NOT_MATCHING_CERT_CN_MSG);
  }

  @Test
  public void certificateRejected_validIssuedByAnotherCA() throws IOException {
    StringBuilder errors = new StringBuilder();

    Set<String> plugins =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_SIGNED_BY_ANOTHER_CA),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::append)
            .pluginsWithValidLicense();
    assertThat(plugins).isEmpty();
    assertThat(errors.toString())
        .isEqualTo(X509LicenseCheck.LICENSED_BSL_PLUGINS_CERT_NOT_VALID_MSG);
  }

  @Test
  public void licenseExpiry_validIssuedByTrustAnchor() throws Exception {
    List<String> errors = new ArrayList<>();

    Map<String, Instant> expiry =
        new X509LicenseCheck(
                bslLicensePath(
                    X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::add)
            .licenseExpiryByPlugin();
    assertThat(expiry)
        .containsExactly(
            BSL_PLUGIN_NAME,
            notAfter(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
            BSL_PLUGIN_NAME_OTHER,
            notAfter(X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN));
    assertThat(expiry.get(BSL_PLUGIN_NAME)).isGreaterThan(INSTANT_WITHIN_X509_VALIDITY_PERIOD);
    assertThat(errors).isEmpty();
  }

  @Test
  public void licenseExpiry_onlyValidCertificatesAreReportedWithoutErrors() throws Exception {
    List<String> errors = new ArrayList<>();

    Map<String, Instant> expiry =
        new X509LicenseCheck(
                bslLicensePath(
                    X509_LICENSE_FILE_CERTIFICATE_SIGNED_BY_ANOTHER_CA,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_HOST,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::add)
            .licenseExpiryByPlugin();
    assertThat(expiry)
        .containsExactly(
            BSL_PLUGIN_NAME, notAfter(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE));
    assertThat(errors).isEmpty();
  }

  @Test
  public void licenseExpiry_latestOfTheLicensesOfThePluginIsKept() {
    Instant earlier = INSTANT_WITHIN_X509_VALIDITY_PERIOD;
    Instant later = INSTANT_AFTER_X509_VALIDITY_PERIOD;
    Map<String, Instant> earlierFirst = new HashMap<>();
    Map<String, Instant> laterFirst = new HashMap<>();

    X509LicenseCheck.keepLatestExpiry(earlierFirst, Set.of(BSL_PLUGIN_NAME), earlier);
    X509LicenseCheck.keepLatestExpiry(
        earlierFirst, Set.of(BSL_PLUGIN_NAME, BSL_PLUGIN_NAME_OTHER), later);
    X509LicenseCheck.keepLatestExpiry(
        laterFirst, Set.of(BSL_PLUGIN_NAME, BSL_PLUGIN_NAME_OTHER), later);
    X509LicenseCheck.keepLatestExpiry(laterFirst, Set.of(BSL_PLUGIN_NAME), earlier);

    assertThat(earlierFirst).containsExactly(BSL_PLUGIN_NAME, later, BSL_PLUGIN_NAME_OTHER, later);
    assertThat(laterFirst).isEqualTo(earlierFirst);
  }

  @Test
  public void licenseExpiry_expiredIsIgnoredWithoutErrors() throws IOException {
    List<String> errors = new ArrayList<>();

    Map<String, Instant> expiry =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> "http://localhost/",
                () -> INSTANT_AFTER_X509_VALIDITY_PERIOD,
                errors::add)
            .licenseExpiryByPlugin();
    assertThat(expiry).isEmpty();
    assertThat(errors).isEmpty();
  }

  @Test
  public void licenseExpiry_missingCanonicalWebUrlIsIgnoredWithoutErrors() throws IOException {
    List<String> errors = new ArrayList<>();

    Map<String, Instant> expiry =
        new X509LicenseCheck(
                bslLicensePath(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> null,
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::add)
            .licenseExpiryByPlugin();
    assertThat(expiry).isEmpty();
    assertThat(errors).isEmpty();
  }

  @Test
  public void licenseExpiry_missingLicenseFileIsIgnoredWithoutErrors() {
    List<String> errors = new ArrayList<>();

    Map<String, Instant> expiry =
        new X509LicenseCheck(
                tempFolder.getRoot().toPath().resolve("missing.cer"),
                () -> "http://localhost/",
                () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
                errors::add)
            .licenseExpiryByPlugin();
    assertThat(expiry).isEmpty();
    assertThat(errors).isEmpty();
  }

  @Test
  public void licenseExpiry_listsTheSamePluginsAsPluginsWithValidLicense() throws IOException {
    for (Instant now :
        List.of(INSTANT_WITHIN_X509_VALIDITY_PERIOD, INSTANT_AFTER_X509_VALIDITY_PERIOD)) {
      for (String canonicalWebUrl : List.of("http://localhost/", "http://wrong-hostname/")) {
        X509LicenseCheck licenseCheck =
            new X509LicenseCheck(
                bslLicensePath(
                    X509_LICENSE_FILE_CERTIFICATE_SIGNED_BY_ANOTHER_CA,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_HOST,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN,
                    X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE),
                () -> canonicalWebUrl,
                () -> now,
                e -> {});
        assertThat(licenseCheck.licenseExpiryByPlugin().keySet())
            .isEqualTo(licenseCheck.pluginsWithValidLicense());
      }
    }
  }

  @Test
  public void licenseExpiry_logsNothingAboveFineLevel() throws IOException {
    Path rejectedCertificates =
        bslLicensePath(
            X509_LICENSE_FILE_CERTIFICATE_SIGNED_BY_ANOTHER_CA,
            X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_HOST,
            X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    X509LicenseCheck validLicense =
        new X509LicenseCheck(
            rejectedCertificates,
            () -> "http://localhost/",
            () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD,
            e -> {});
    X509LicenseCheck expiredLicense =
        new X509LicenseCheck(
            rejectedCertificates,
            () -> "http://localhost/",
            () -> INSTANT_AFTER_X509_VALIDITY_PERIOD,
            e -> {});
    X509LicenseCheck noCanonicalWebUrl =
        new X509LicenseCheck(
            rejectedCertificates, () -> null, () -> INSTANT_WITHIN_X509_VALIDITY_PERIOD, e -> {});

    List<LogRecord> logged = new ArrayList<>();
    Handler logCapture =
        new Handler() {
          @Override
          public void publish(LogRecord logRecord) {
            if (logRecord.getLevel().intValue() > Level.FINE.intValue()) {
              logged.add(logRecord);
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    Logger licenseCheckLogger = Logger.getLogger(X509LicenseCheck.class.getName());
    licenseCheckLogger.addHandler(logCapture);
    try {
      Map<String, Instant> unused = validLicense.licenseExpiryByPlugin();
      unused = expiredLicense.licenseExpiryByPlugin();
      unused = noCanonicalWebUrl.licenseExpiryByPlugin();
      assertThat(logged).isEmpty();

      // Prove that the logs are captured, as the regular license check is expected to log
      Set<String> unusedPlugins = validLicense.pluginsWithValidLicense();
      assertThat(logged).isNotEmpty();
    } finally {
      licenseCheckLogger.removeHandler(logCapture);
    }
  }

  private static Instant notAfter(CharSequence certificate) throws CertificateException {
    return ((X509Certificate)
            CertificateFactory.getInstance("X.509")
                .generateCertificate(
                    new ByteArrayInputStream(
                        certificate.toString().getBytes(StandardCharsets.UTF_8))))
        .getNotAfter()
        .toInstant();
  }

  private Path bslLicensePath(CharSequence... licenseCerts) throws IOException {
    return Files.writeString(tempFolder.newFile().toPath(), String.join("\n", licenseCerts));
  }
}
