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

import com.google.inject.ImplementedBy;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

@ImplementedBy(X509LicenseCheck.class)
interface LicenseCheck {
  /**
   * Returns the plugins that currently have a valid license.
   *
   * @deprecated use the keys of {@link #licenseExpiryByPlugin()} instead
   */
  @Deprecated
  default Set<String> pluginsWithValidLicense() {
    return licenseExpiryByPlugin().keySet();
  }

  /**
   * Returns the expiry date of the license of every plugin that currently has a valid one.
   *
   * @return lowercase plugin name to the latest expiry date among its valid certificates; plugins
   *     with an expired or missing license are absent
   */
  Map<String, Instant> licenseExpiryByPlugin();
}
