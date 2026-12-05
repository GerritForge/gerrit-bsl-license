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

import com.google.common.annotations.VisibleForTesting;
import com.google.common.flogger.FluentLogger;
import com.google.gerrit.extensions.annotations.PluginName;
import com.google.gerrit.extensions.events.LifecycleListener;
import com.google.gerrit.extensions.registration.RegistrationHandle;
import com.google.gerrit.lifecycle.LifecycleModule;
import com.google.gerrit.metrics.CallbackMetric0;
import com.google.gerrit.metrics.Description;
import com.google.gerrit.metrics.MetricMaker;
import com.google.gerrit.server.plugins.PluginMetricMaker;
import com.google.inject.Inject;
import com.google.inject.Module;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/**
 * Exposes the number of days left before the BSL license of the plugin expires.
 *
 * <p>The metric exists only while the plugin has a valid license. The license is looked up when the
 * plugin starts, when an administrator logs in, when the license expires and at least once a day.
 */
@Singleton
class LicenseExpiryMetric implements LifecycleListener {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  static final String METRIC_NAME = "bsl_license/days_to_expiry";

  private final MetricMaker metricMaker;
  private final String pluginName;
  private final Provider<Instant> nowProvider;

  private CallbackMetric0<Long> metric;
  private RegistrationHandle metricHandle;
  private Instant licenseExpiryInstant;

  static Module module() {
    return new LifecycleModule() {
      @Override
      protected void configure() {
        listener().to(LicenseExpiryMetric.class);
      }
    };
  }

  /**
   * Returns the metric of a component loaded with {@code gerrit.installModule}, which is named as
   * the ones of the plugins even though Gerrit does not prefix the metrics of the lib modules.
   */
  static LicenseExpiryMetric forLibModule(
      MetricMaker metricMaker, String libModuleName, Provider<Instant> nowProvider) {
    return new LicenseExpiryMetric(
        new PluginMetricMaker(metricMaker, "plugins/" + libModuleName), libModuleName, nowProvider);
  }

  @VisibleForTesting
  @Inject
  LicenseExpiryMetric(
      MetricMaker metricMaker,
      @PluginName String pluginName,
      @InstantNow Provider<Instant> nowProvider) {
    this.metricMaker = metricMaker;
    this.pluginName = pluginName;
    this.nowProvider = nowProvider;
  }

  @Override
  public synchronized void start() {}

  @Override
  public synchronized void stop() {
    unregister();
  }

  synchronized void update(Map<String, Instant> pluginsExpiryInstants) {
    licenseExpiryInstant = pluginsExpiryInstants.get(pluginName.toLowerCase(Locale.ROOT));
    if (licenseExpiryInstant == null) {
      unregister();
      return;
    }

    if (metricHandle != null) {
      metric.set(daysToExpiry());
      return;
    }
    register();
  }

  private void register() {
    metric =
        metricMaker.newCallbackMetric(
            METRIC_NAME,
            Long.class,
            new Description("Days left before the BSL license of this plugin expires")
                .setGauge()
                .setUnit("days"));
    // Avoid exposing the default value of zero between the registration and the first trigger
    metricHandle = metricMaker.newTrigger(metric, this::updateMetric);
  }

  private synchronized void updateMetric() {
    if (metric != null) {
      metric.set(daysToExpiry());
    }
  }

  private void unregister() {
    if (metricHandle == null) {
      return;
    }
    metricHandle.remove();
    metricHandle = null;
    metric = null;
  }

  private synchronized long daysToExpiry() {
    if (licenseExpiryInstant == null) {
      return 0;
    }
    return Math.max(0, Duration.between(nowProvider.get(), licenseExpiryInstant).toDays());
  }
}
