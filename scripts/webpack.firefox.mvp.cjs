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
