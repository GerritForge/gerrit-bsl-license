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
import static javax.servlet.http.HttpServletResponse.SC_MOVED_TEMPORARILY;
import static javax.servlet.http.HttpServletResponse.SC_OK;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.permissions.PermissionBackend;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.Before;
import org.junit.Test;

public class RefreshLicenseExpiryMetricOnAdminLoginTest {
  private final IdentifiedUser user = mock(IdentifiedUser.class);
  private final HttpServletRequest request = mock(HttpServletRequest.class);
  private final HttpServletResponse response = mock(HttpServletResponse.class);
  private final PermissionBackend permissionBackend = mock(PermissionBackend.class);
  private final PermissionBackend.WithUser userPermissions = mock(PermissionBackend.WithUser.class);
  private final LicenseExpiryMetric licenseExpiryMetric = mock(LicenseExpiryMetric.class);

  private RefreshLicenseExpiryMetricOnAdminLogin listener;

  @Before
  public void setUp() {
    when(permissionBackend.user(user)).thenReturn(userPermissions);
    listener = new RefreshLicenseExpiryMetricOnAdminLogin(permissionBackend, licenseExpiryMetric);
  }

  @Test
  public void adminLoginRefreshesTheMetric() {
    when(response.getStatus()).thenReturn(SC_MOVED_TEMPORARILY);
    when(userPermissions.testOrFalse(ADMINISTRATE_SERVER)).thenReturn(true);

    listener.onLogin(user, request, response);

    verify(licenseExpiryMetric).refresh();
  }

  @Test
  public void nonAdminLoginDoesNotRefreshTheMetric() {
    when(response.getStatus()).thenReturn(SC_MOVED_TEMPORARILY);
    when(userPermissions.testOrFalse(ADMINISTRATE_SERVER)).thenReturn(false);

    listener.onLogin(user, request, response);

    verify(licenseExpiryMetric, never()).refresh();
  }

  @Test
  public void requestOtherThanLoginDoesNotRefreshTheMetric() {
    when(response.getStatus()).thenReturn(SC_OK);
    when(userPermissions.testOrFalse(ADMINISTRATE_SERVER)).thenReturn(true);

    listener.onLogin(user, request, response);

    verify(licenseExpiryMetric, never()).refresh();
  }
}
