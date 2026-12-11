// @ts-check
import { defineConfig } from 'astro/config';

// https://astro.build/config
export default defineConfig({
    // build straight into the tracked root dist/ that gets deployed
    outDir: '../dist',
});
