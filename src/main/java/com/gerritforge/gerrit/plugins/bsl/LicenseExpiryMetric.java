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
import com.google.gerrit.common.Nullable;
import com.google.gerrit.extensions.annotations.PluginName;
import com.google.gerrit.extensions.events.LifecycleListener;
import com.google.gerrit.extensions.registration.DynamicSet;
import com.google.gerrit.extensions.registration.RegistrationHandle;
import com.google.gerrit.httpd.WebLoginListener;
import com.google.gerrit.lifecycle.LifecycleModule;
import com.google.gerrit.metrics.CallbackMetric0;
import com.google.gerrit.metrics.Description;
import com.google.gerrit.metrics.MetricMaker;
import com.google.gerrit.server.git.WorkQueue;
import com.google.gerrit.server.plugins.PluginMetricMaker;
import com.google.inject.Inject;
import com.google.inject.Module;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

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
  static final Duration REFRESH_INTERVAL = Duration.ofDays(1);
  // A plugin reload starts the new plugin instance before stopping the old one. The new instance
  // cannot register the metric as long as the old one exposes it with the very same name, and the
  // old instance removes by name, when stopping, all the metrics it has ever registered.
  // Register therefore the metric again once the old instance is stopped.
  static final Duration REFRESH_AFTER_START = Duration.ofMinutes(1);

  private final MetricMaker metricMaker;
  private final String pluginName;
  private final LicenseCheck licenseCheck;
  private final Provider<Instant> nowProvider;
  private final ScheduledExecutorService executor;

  private volatile Instant licenseExpiry;
  private CallbackMetric0<Long> metric;
  private RegistrationHandle metricHandle;
  private ScheduledFuture<?> refreshAfterStart;
  private ScheduledFuture<?> nextRefresh;
  private boolean stopped;

  static Module module() {
    return new LifecycleModule() {
      @Override
      protected void configure() {
        listener().to(LicenseExpiryMetric.class);
        DynamicSet.bind(binder(), WebLoginListener.class)
            .to(RefreshLicenseExpiryMetricOnAdminLogin.class);
      }
    };
  }

  @Inject
  LicenseExpiryMetric(
      MetricMaker metricMaker,
      @PluginName String pluginName,
      LicenseCheck licenseCheck,
      @InstantNow Provider<Instant> nowProvider,
      WorkQueue workQueue) {
    this(metricMaker, pluginName, licenseCheck, nowProvider, workQueue.getDefaultQueue());
  }

  /**
   * Returns the metric of a component loaded with {@code gerrit.installModule}, which is named as
   * the ones of the plugins even though Gerrit does not prefix the metrics of the lib modules.
   */
  static LicenseExpiryMetric forLibModule(
      MetricMaker metricMaker,
      String libModuleName,
      LicenseCheck licenseCheck,
      Provider<Instant> nowProvider,
      ScheduledExecutorService executor) {
    return new LicenseExpiryMetric(
        new PluginMetricMaker(metricMaker, "plugins/" + libModuleName),
        libModuleName,
        licenseCheck,
        nowProvider,
        executor);
  }

  @VisibleForTesting
  LicenseExpiryMetric(
      MetricMaker metricMaker,
      String pluginName,
      LicenseCheck licenseCheck,
      Provider<Instant> nowProvider,
      ScheduledExecutorService executor) {
    this.metricMaker = metricMaker;
    this.pluginName = pluginName;
    this.licenseCheck = licenseCheck;
    this.nowProvider = nowProvider;
    this.executor = executor;
  }

  @Override
  public synchronized void start() {
    // Failing is expected on a plugin reload, see REFRESH_AFTER_START
    refresh(Level.FINE);
    refreshAfterStart = schedule(this::registerAgainAndRefresh, REFRESH_AFTER_START);
  }

  @Override
  public synchronized void stop() {
    stopped = true;
    cancel(refreshAfterStart);
    cancel(nextRefresh);
    unregister();
  }

  synchronized void refresh() {
    refresh(Level.WARNING);
  }

  private void refresh(Level failureLogLevel) {
    if (stopped) {
      return;
    }
    Duration nextRefreshDelay = REFRESH_INTERVAL;
    try {
      Instant expiry =
          licenseCheck.licenseExpiryByPlugin().get(pluginName.toLowerCase(Locale.ROOT));
      if (expiry != null) {
        licenseExpiry = expiry;
        register();
      } else if (unregister()) {
        logger.atWarning().log(
            "[BSL License] The license of %s is expired or missing: removed the metric %s",
            pluginName, METRIC_NAME);
      }
      nextRefreshDelay = nextRefreshDelay();
    } catch (RuntimeException e) {
      logger.at(failureLogLevel).withCause(e).log(
          "[BSL License] Unable to refresh the metric %s of %s", METRIC_NAME, pluginName);
      if (metricHandle != null && nowProvider.get().isAfter(licenseExpiry)) {
        unregister();
      }
    }
    cancel(nextRefresh);
    nextRefresh = schedule(this::refresh, nextRefreshDelay);
  }

  private synchronized void registerAgainAndRefresh() {
    if (stopped) {
      return;
    }
    unregister();
    refresh();
  }

  private void register() {
    if (metricHandle != null) {
      metric.set(daysToExpiry());
      return;
    }
    CallbackMetric0<Long> newMetric =
        metricMaker.newCallbackMetric(
            METRIC_NAME,
            Long.class,
            new Description("Days left before the BSL license of this plugin expires")
                .setGauge()
                .setUnit("days"));
    // Avoid exposing the default value of zero between the registration and the first trigger
    newMetric.set(daysToExpiry());
    metricHandle = metricMaker.newTrigger(newMetric, () -> newMetric.set(daysToExpiry()));
    metric = newMetric;
  }

  private boolean unregister() {
    if (metricHandle == null) {
      return false;
    }
    metricHandle.remove();
    metricHandle = null;
    metric = null;
    return true;
  }

  private long daysToExpiry() {
    return Math.max(0, Duration.between(nowProvider.get(), licenseExpiry).toDays());
  }

  private Duration nextRefreshDelay() {
    if (metricHandle == null) {
      return REFRESH_INTERVAL;
    }
    // A license is still valid at its expiry instant, hence look it up right after it
    Duration rightAfterExpiry = Duration.between(nowProvider.get(), licenseExpiry).plusSeconds(1);
    if (rightAfterExpiry.compareTo(Duration.ofSeconds(1)) < 0) {
      return Duration.ofSeconds(1);
    }
    return rightAfterExpiry.compareTo(REFRESH_INTERVAL) < 0 ? rightAfterExpiry : REFRESH_INTERVAL;
  }

  @Nullable
  private ScheduledFuture<?> schedule(Runnable task, Duration delay) {
    try {
      return executor.schedule(
          new Runnable() {
            @Override
            public void run() {
              task.run();
            }

            @Override
            public String toString() {
              return String.format("[BSL License] Refresh %s of %s", METRIC_NAME, pluginName);
            }
          },
          delay.toSeconds(),
          TimeUnit.SECONDS);
    } catch (RejectedExecutionException e) {
      logger.atFine().withCause(e).log(
          "[BSL License] Unable to schedule the refresh of the metric %s of %s",
          METRIC_NAME, pluginName);
      return null;
    }
  }

  private static void cancel(@Nullable ScheduledFuture<?> scheduled) {
    if (scheduled != null) {
      scheduled.cancel(false);
    }
  }
}
