# Gerrit BSL Licensing Awareness Plugin

In September 2025, GerritForge transitioned select Gerrit Code Review plugins to a
[Business Source License (BSL) policy](https://gitenterprise.me/2025/09/30/re-licensing-gerritforge-plugins-welcome-to-gerrit-enterprise/). 

This project serves as a foundational library to support that transition.
It equips GerritForge's BSL-licensed plugins with the ability to automatically redirect Gerrit
administrators to a dedicated licensing page.

This ensures that admins maintain full visibility and awareness when their Gerrit ecosystem
includes plugins governed by the BSL.

## ⚖️  License

This project is licensed under the **Business Source License 1.1** (BSL 1.1). 

BSL is a "source-available" license that balances the collaborative benefits of
 open-source access with temporary commercial restrictions. 

* **License Details:** The complete text of the BSL 1.1 can be found in the `LICENSE` file at
  the root of this repository.

* **Commercial Support:** If your intended use case exceeds the scope of the **Additional Use Grant**
  and you require a commercial license, please reach out to [GerritForge Sales](https://gerritforge.com/contact).

## 📈 Metrics

Every plugin that includes this library and has a valid BSL license exposes the metric:

* `plugins/<plugin-name>/bsl_license/days_to_expiry`: number of whole days left before the BSL
  license of the plugin expires; `0` means that the license expires in less than 24 hours.

The `plugins/<plugin-name>/` prefix is the Gerrit default for the metrics of a plugin and can be
different for the plugins that define their own metrics prefix.

The metric is exposed only while the plugin has a valid license: a plugin with an expired or
missing license has no metric at all. When monitoring the license expiration, alert therefore on
both the metric getting below a threshold and the metric being absent.

The license is looked up when the plugin is loaded, when a Gerrit administrator logs in, when
the license expires and at least once a day. A renewed license is therefore reflected in the metric
within 24 hours, or right after the login of an administrator.

The metric is missing for about one minute after the reload of a plugin: tolerate its absence for
a few minutes before alerting.

The components loaded with `gerrit.installModule` expose the same metric, where `<plugin-name>` is
the name of the component.

The plugin metric is available only when Gerrit runs with its HTTP daemon enabled.

> **NOTE**: The metric is missing for about one minute after the reload of a plugin: tolerate
> its absence for a few minutes before alerting.

## 🛠️ How to Build

This plugin must be built from within the Gerrit Code Review source tree. 

### Prerequisites

Ensure that this repository's directory is linked or cloned into the `plugins/` directory of your Gerrit source tree.

### Build Steps

1. Navigate to the root of your Gerrit source tree.
2. Run the following Bazelisk command:

```bash
bazelisk build //plugins/gerrit-bsl-license
```

### Artifact Location

Upon a successful build, the compiled .jar artifact will be available at:

```
bazel-bin/plugins/gerrit-bsl-license/gerrit-bsl-license.jar
```
