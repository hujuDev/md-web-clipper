const path = require("path");

const upstreamConfig = require(path.join(
  __dirname,
  "..",
  "upstream",
  "obsidian-clipper",
  "webpack.config.js",
));

module.exports = (env, argv) => {
  const configs = upstreamConfig(env, argv);

  for (const config of Array.isArray(configs) ? configs : [configs]) {
    config.resolve = config.resolve ?? {};
    config.resolve.alias = {
      ...(config.resolve.alias ?? {}),
      // The mobile wrapper can keep one Gecko tab alive across an external
      // app handoff. Guard Defuddle against dynamic pages whose head metadata
      // still describes the previous URL while their body has already moved.
      "defuddle$": path.join(
        __dirname,
        "..",
        "extension",
        "reliable-defuddle.mjs",
      ),
    };

    config.module = config.module ?? {};
    config.module.rules = [
      {
        test: /[\\/]src[\\/](background|core[\\/]popup|utils[\\/]hotkeys|utils[\\/]reader|utils[\\/]highlighter)\.ts$/,
        enforce: "pre",
        use: path.join(__dirname, "..", "extension", "android-source-loader.cjs"),
      },
      ...(config.module.rules ?? []),
    ];

    for (const rule of config.module?.rules ?? []) {
      for (const loader of Array.isArray(rule.use) ? rule.use : [rule.use]) {
        if (
          typeof loader === "object" &&
          loader?.loader?.includes("ts-loader")
        ) {
          loader.options = {
            ...loader.options,
            transpileOnly: true,
          };
        }
      }
    }
  }

  return configs;
};
