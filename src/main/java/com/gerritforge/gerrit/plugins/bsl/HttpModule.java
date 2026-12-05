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
import com.google.gerrit.extensions.registration.DynamicSet;
import com.google.gerrit.httpd.WebLoginListener;
import com.google.inject.AbstractModule;

public class HttpModule extends AbstractModule {

  @Override
  protected void configure() {
    configureRedirectOnLogin();
    configureLicenseExpiryMetric();
    install(X509LicenseCheck.module());
  }

  @VisibleForTesting
  protected void configureLicenseExpiryMetric() {
    install(LicenseExpiryMetric.module());
  }

  @VisibleForTesting
  protected void configureRedirectOnLogin() {
    DynamicSet.bind(binder(), WebLoginListener.class).to(RedirectAdminsToBslUrl.class);
  }
}
