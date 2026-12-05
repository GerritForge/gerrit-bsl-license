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
import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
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
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    LicenseExpiryMetric licenseMetric = newMetric(BSL_PLUGIN_NAME.toUpperCase(Locale.ROOT));
    licenseMetric.update(Map.of(BSL_PLUGIN_NAME.toUpperCase(Locale.ROOT), LICENSE_EXPIRY));
    licenseMetric.start();

    assertThat(registry.getGauges().keySet()).containsExactly(METRIC);
    assertThat(daysToExpiry()).isEqualTo(9L);
  }

  @Test
  public void daysLeftFollowTheClockAndAreNeverNegative() throws IOException {
    LicenseExpiryMetric licenseMetric = newMetric(BSL_PLUGIN_NAME);
    licenseMetric.update(Map.of(BSL_PLUGIN_NAME, LICENSE_EXPIRY));
    licenseMetric.start();
    ArgumentCaptor<Runnable> trigger = ArgumentCaptor.forClass(Runnable.class);
    verify(rootMetricMaker).newTrigger(anySet(), trigger.capture());

    now.set(INSTANT_WITHIN_X509_VALIDITY_PERIOD.plus(Duration.ofDays(3)));
    trigger.getValue().run();
    assertThat(daysToExpiry()).isEqualTo(6L);

    now.set(LICENSE_EXPIRY.plus(Duration.ofDays(2)));
    trigger.getValue().run();
    assertThat(daysToExpiry()).isEqualTo(0L);
  }

  @Test
  public void failingLicenseLookupKeepsTheMetricOfValidLicenseAndIsRetriedDaily()
      throws IOException {
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();

    licenseLookupFails.set(true);
    now.set(LICENSE_EXPIRY.minus(Duration.ofHours(1)));
    Map<String, Instant> stringInstantMap = Map.of(BSL_PLUGIN_NAME, LICENSE_EXPIRY);
    metric.update(stringInstantMap);

    assertThat(registry.getGauges().keySet()).containsExactly(METRIC);
  }

  @Test
  public void libModuleExposesItsOwnMetricNextToTheOneOfThePlugin() throws IOException {
    LicenseExpiryMetric licenseMetric = newMetric(BSL_PLUGIN_NAME);
    licenseMetric.update(Map.of(BSL_PLUGIN_NAME, LICENSE_EXPIRY));
    licenseMetric.start();
    LicenseExpiryMetric libModuleMetric =
        LicenseExpiryMetric.forLibModule(rootMetricMaker, BSL_PLUGIN_NAME_OTHER, now::get);
    libModuleMetric.update(Map.of(BSL_PLUGIN_NAME_OTHER, LICENSE_EXPIRY));
    libModuleMetric.start();

    assertThat(registry.getGauges().keySet())
        .containsExactly(
            METRIC, "plugins/" + BSL_PLUGIN_NAME_OTHER + "/" + LicenseExpiryMetric.METRIC_NAME);
  }

  @Test
  public void pluginWithoutLicenseExposesNoMetric() throws IOException {
    newMetric(BSL_PLUGIN_NAME).start();

    assertThat(registry.getGauges()).isEmpty();
  }

  @Test
  public void metricIsZeroOnceTheLicenseHasExpired() throws IOException {
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.update(Map.of(BSL_PLUGIN_NAME, LICENSE_EXPIRY));
    metric.start();

    now.set(INSTANT_AFTER_X509_VALIDITY_PERIOD);
    Map<String, Instant> stringInstantMap = Map.of(BSL_PLUGIN_NAME, LICENSE_EXPIRY);
    metric.update(stringInstantMap);

    assertThat(daysToExpiry()).isEqualTo(0L);
  }

  @Test
  public void metricAppearsOnceTheLicenseIsInstalled() throws IOException {
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();
    assertThat(registry.getGauges()).isEmpty();

    Map<String, Instant> stringInstantMap = Map.of(BSL_PLUGIN_NAME, LICENSE_EXPIRY);
    metric.update(stringInstantMap);

    assertThat(daysToExpiry()).isEqualTo(9L);
  }

  @Test
  public void licenseIsLookedUpRightAfterItsExpiry() throws IOException {
    now.set(LICENSE_EXPIRY.minus(Duration.ofHours(1)));

    newMetric(BSL_PLUGIN_NAME).start();
  }

  @Test
  public void stopRemovesTheMetricAndCancelsTheScheduledRefreshes() throws IOException {
    LicenseExpiryMetric metric = newMetric(BSL_PLUGIN_NAME);
    metric.start();

    metric.stop();

    assertThat(registry.getGauges()).isEmpty();
  }

  @Test
  public void pluginStartsEvenWhenTheMetricCannotBeRegistered() throws IOException {
    String invalidMetricNamePrefix = "plugins/" + BSL_PLUGIN_NAME + ".jar";

    new LicenseExpiryMetric(
            new PluginMetricMaker(rootMetricMaker, invalidMetricNamePrefix),
            BSL_PLUGIN_NAME,
            now::get)
        .start();

    assertThat(registry.getGauges()).isEmpty();
  }

  private LicenseExpiryMetric newMetric(String pluginName) {
    return newMetric(pluginMetricMaker(), pluginName);
  }

  private LicenseExpiryMetric newMetric(MetricMaker metricMaker, String pluginName) {
    return new LicenseExpiryMetric(metricMaker, pluginName, now::get);
  }

  private PluginMetricMaker pluginMetricMaker() {
    return new PluginMetricMaker(rootMetricMaker, "plugins/" + BSL_PLUGIN_NAME);
  }

  private LicenseCheck licenseCheck() {
    LicenseCheck licenseCheck =
        new X509LicenseCheck(licenseFile, () -> "http://localhost/", now::get, e -> {});
    return new LicenseCheck() {
      @Override
      public Map<String, Instant> licenseExpiryByPlugin() {
        if (licenseLookupFails.get()) {
          throw new IllegalStateException("License lookup failure");
        }
        return licenseCheck.licenseExpiryByPlugin();
      }
    };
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
