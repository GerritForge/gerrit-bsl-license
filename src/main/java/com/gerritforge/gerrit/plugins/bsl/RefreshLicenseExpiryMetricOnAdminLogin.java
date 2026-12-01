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

import static com.google.gerrit.server.permissions.GlobalPermission.ADMINISTRATE_SERVER;

import com.google.gerrit.httpd.WebLoginListener;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

@Singleton
class RefreshLicenseExpiryMetricOnAdminLogin implements WebLoginListener {
  private final PermissionBackend permissionBackend;
  private final LicenseExpiryMetric licenseExpiryMetric;

  @Inject
  RefreshLicenseExpiryMetricOnAdminLogin(
      PermissionBackend permissionBackend, LicenseExpiryMetric licenseExpiryMetric) {
    this.permissionBackend = permissionBackend;
    this.licenseExpiryMetric = licenseExpiryMetric;
  }

  @Override
  public void onLogin(
      IdentifiedUser user, HttpServletRequest request, HttpServletResponse response) {
    if (RedirectAdminsToBslUrl.isLoginRedirect(response)
        && permissionBackend.user(user).testOrFalse(ADMINISTRATE_SERVER)) {
      licenseExpiryMetric.refresh();
    }
  }

  @Override
  public void onLogout(
      IdentifiedUser user, HttpServletRequest request, HttpServletResponse response) {}
}
