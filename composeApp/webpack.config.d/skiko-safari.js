// Safari 27.2 : page blanche de la version web (appels terminaux de skiko.mjs vers WebAssembly).
// Voir composeApp/webpack/skiko-sans-appel-terminal.cjs.
config.module.rules.push({
    test: /[\\/]skiko\.mjs$/,
    use: [require('path').resolve(__dirname, '../../../../composeApp/webpack/skiko-sans-appel-terminal.cjs')]
});
