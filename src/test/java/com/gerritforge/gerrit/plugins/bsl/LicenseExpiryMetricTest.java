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
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN;
import static com.gerritforge.gerrit.plugins.bsl.X509TestCertificatesFixture.X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE;
import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.codahale.metrics.Gauge;
import com.codahale.metrics.MetricRegistry;
import com.google.gerrit.metrics.MetricMaker;
import com.google.gerrit.metrics.MetricsReservoirConfig;
import com.google.gerrit.metrics.dropwizard.DropWizardMetricMaker;
import com.google.gerrit.server.plugins.PluginMetricMaker;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;

public class LicenseExpiryMetricTest {
  private static final String METRIC =
      "plugins/" + BSL_PLUGIN_NAME + "/" + LicenseExpiryMetric.METRIC_NAME;
  private static final Instant LICENSE_EXPIRY = Instant.parse("2026-12-05T20:15:17Z");

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  private final AtomicReference<Instant> now =
      new AtomicReference<>(INSTANT_WITHIN_X509_VALIDITY_PERIOD);
  private final AtomicBoolean licenseLookupFails = new AtomicBoolean();
  private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
  private final ScheduledFuture<?> scheduled = mock(ScheduledFuture.class);

  private MetricRegistry registry;
  private MetricMaker rootMetricMaker;
  private Path licenseFile;

  @Before
  public void setUp() throws IOException {
    Injector injector =
        Guice.createInjector(
            new AbstractModule() {
              @Override
              protected void configure() {
                install(new DropWizardMetricMaker.ApiModule(mock(MetricsReservoirConfig.class)));
              }
            });
    registry = injector.getInstance(MetricRegistry.class);
    rootMetricMaker = spy(injector.getInstance(MetricMaker.class));
    licenseFile = tempFolder.getRoot().toPath().resolve("gerritforge-bsl-license.cer");
    doReturn(scheduled).when(executor).schedule(any(Runnable.class), anyLong(), any());
  }

  @Test
  public void licensedPluginExposesTheDaysLeftToTheLicenseExpiry() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);

    newMetric(BSL_PLUGIN_NAME.toUpperCase(Locale.ROOT)).start();

    assertThat(registry.getGauges().keySet()).containsExactly(METRIC);
    assertThat(daysToExpiry()).isEqualTo(9L);
  }

  @Test
  public void daysLeftFollowTheClockAndAreNeverNegative() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    newMetric(BSL_PLUGIN_NAME).start();
    ArgumentCaptor<Runnable> trigger = ArgumentCaptor.forClass(Runnable.class);
    verify(rootMetricMaker).newTrigger(anySet(), trigger.capture());

    now.set(INSTANT_WITHIN_X509_VALIDITY_PERIOD.plus(Duration.ofDays(3)));
    Files.delete(licenseFile);
    trigger.getValue().run();
    assertThat(daysToExpiry()).isEqualTo(6L);

    now.set(LICENSE_EXPIRY.plus(Duration.ofDays(2)));
    trigger.getValue().run();
    assertThat(daysToExpiry()).isEqualTo(0L);
  }

  @Test
  public void failingLicenseLookupKeepsTheMetricOfValidLicenseAndIsRetriedDaily()
      throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();

    licenseLookupFails.set(true);
    now.set(LICENSE_EXPIRY.minus(Duration.ofHours(1)));
    metric.refresh();

    assertThat(registry.getGauges().keySet()).containsExactly(METRIC);
    assertThat(scheduledDelaysInSeconds())
        .containsExactly(
            LicenseExpiryMetric.REFRESH_INTERVAL.toSeconds(),
            LicenseExpiryMetric.REFRESH_AFTER_START.toSeconds(),
            LicenseExpiryMetric.REFRESH_INTERVAL.toSeconds())
        .inOrder();
  }

  @Test
  public void libModuleExposesItsOwnMetricNextToTheOneOfThePlugin() throws IOException {
    installLicense(
        X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE,
        X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN);

    newMetric(BSL_PLUGIN_NAME).start();
    LicenseExpiryMetric.forLibModule(
            rootMetricMaker, BSL_PLUGIN_NAME_OTHER, licenseCheck(), now::get, executor)
        .start();

    assertThat(registry.getGauges().keySet())
        .containsExactly(
            METRIC, "plugins/" + BSL_PLUGIN_NAME_OTHER + "/" + LicenseExpiryMetric.METRIC_NAME);
  }

  @Test
  public void pluginWithoutLicenseExposesNoMetric() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_ANOTHER_PLUGIN);

    newMetric(BSL_PLUGIN_NAME).start();

    assertThat(registry.getGauges()).isEmpty();
  }

  @Test
  public void metricIsRemovedOnceTheLicenseHasExpired() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();

    now.set(INSTANT_AFTER_X509_VALIDITY_PERIOD);
    metric.refresh();

    assertThat(registry.getGauges()).isEmpty();
  }

  @Test
  public void metricAppearsOnceTheLicenseIsInstalled() throws IOException {
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();
    assertThat(registry.getGauges()).isEmpty();

    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    metric.refresh();

    assertThat(daysToExpiry()).isEqualTo(9L);
  }

  @Test
  public void licenseIsLookedUpDailyAndShortlyAfterStart() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);

    newMetric(BSL_PLUGIN_NAME).start();

    assertThat(scheduledDelaysInSeconds())
        .containsExactly(
            LicenseExpiryMetric.REFRESH_INTERVAL.toSeconds(),
            LicenseExpiryMetric.REFRESH_AFTER_START.toSeconds());
  }

  @Test
  public void licenseIsLookedUpRightAfterItsExpiry() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    now.set(LICENSE_EXPIRY.minus(Duration.ofHours(1)));

    newMetric(BSL_PLUGIN_NAME).start();

    assertThat(scheduledDelaysInSeconds())
        .containsExactly(
            Duration.ofHours(1).plusSeconds(1).toSeconds(),
            LicenseExpiryMetric.REFRESH_AFTER_START.toSeconds());
  }

  @Test
  public void stopRemovesTheMetricAndCancelsTheScheduledRefreshes() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();

    metric.stop();

    assertThat(registry.getGauges()).isEmpty();
    verify(scheduled, times(2)).cancel(false);

    metric.refresh();
    assertThat(registry.getGauges()).isEmpty();
  }

  @Test
  public void metricOfReloadedPluginSurvivesTheStopOfThePreviousPluginInstance()
      throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    PluginMetricMaker previousMetricMaker = pluginMetricMaker();
    LicenseExpiryMetric previousInstance = newMetric(previousMetricMaker, BSL_PLUGIN_NAME);
    previousInstance.start();
    ArgumentCaptor<Runnable> scheduledTasks = ArgumentCaptor.forClass(Runnable.class);

    // Gerrit starts the reloaded plugin before stopping the previous instance
    LicenseExpiryMetric reloadedInstance = newMetric(BSL_PLUGIN_NAME);
    reloadedInstance.start();
    verify(executor, times(4)).schedule(scheduledTasks.capture(), anyLong(), any());
    previousInstance.stop();
    previousMetricMaker.stop();
    assertThat(registry.getGauges()).isEmpty();

    Runnable refreshAfterStartOfReloadedInstance = scheduledTasks.getAllValues().get(3);
    refreshAfterStartOfReloadedInstance.run();

    assertThat(daysToExpiry()).isEqualTo(9L);
  }

  @Test
  public void pluginStartsEvenWhenTheMetricCannotBeRegistered() throws IOException {
    installLicense(X509_LICENSE_FILE_CERTIFICATE_FOR_GERRIT_BSL_LICENSE);
    String invalidMetricNamePrefix = "plugins/" + BSL_PLUGIN_NAME + ".jar";

    new LicenseExpiryMetric(
            new PluginMetricMaker(rootMetricMaker, invalidMetricNamePrefix),
            BSL_PLUGIN_NAME,
            licenseCheck(),
            now::get,
            executor)
        .start();

    assertThat(registry.getGauges()).isEmpty();
    verify(executor)
        .schedule(
            any(Runnable.class),
            eq(LicenseExpiryMetric.REFRESH_INTERVAL.toSeconds()),
            eq(TimeUnit.SECONDS));
  }

  private LicenseExpiryMetric newMetric(String pluginName) {
    return newMetric(pluginMetricMaker(), pluginName);
  }

  private LicenseExpiryMetric newMetric(MetricMaker metricMaker, String pluginName) {
    return new LicenseExpiryMetric(metricMaker, pluginName, licenseCheck(), now::get, executor);
  }

  private PluginMetricMaker pluginMetricMaker() {
    return new PluginMetricMaker(rootMetricMaker, "plugins/" + BSL_PLUGIN_NAME);
  }

  private LicenseCheck licenseCheck() {
    LicenseCheck licenseCheck =
        new X509LicenseCheck(licenseFile, () -> "http://localhost/", now::get, e -> {});
    return new LicenseCheck() {
      @Override
      public Set<String> pluginsWithValidLicense() {
        return licenseCheck.pluginsWithValidLicense();
      }

      @Override
      public Map<String, Instant> licenseExpiryByPlugin() {
        if (licenseLookupFails.get()) {
          throw new IllegalStateException("License lookup failure");
        }
        return licenseCheck.licenseExpiryByPlugin();
      }
    };
  }

  private void installLicense(CharSequence... licenseCerts) throws IOException {
    Files.writeString(licenseFile, String.join("\n", licenseCerts));
  }

  private Object daysToExpiry() {
    Gauge<?> gauge = registry.getGauges().get(METRIC);
    assertThat(gauge).isNotNull();
    return gauge.getValue();
  }

  private List<Long> scheduledDelaysInSeconds() {
    ArgumentCaptor<Long> delays = ArgumentCaptor.forClass(Long.class);
    verify(executor, atLeastOnce())
        .schedule(any(Runnable.class), delays.capture(), eq(TimeUnit.SECONDS));
    return delays.getAllValues();
  }
}
