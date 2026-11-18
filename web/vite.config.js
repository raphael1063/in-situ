import { defineConfig } from 'vite';

// The sample site guide is shared with the Android app (android/app/src/main/assets/sample_guide.json).
export default defineConfig({ server: { fs: { allow: ['..'] } } });
