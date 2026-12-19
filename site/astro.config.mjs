import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

export default defineConfig({
  site: 'https://torph-compose.c5inco.dev',
  integrations: [
    starlight({
      title: 'Torph',
      description: 'Morphing text animations for Jetpack Compose and Compose Multiplatform.',
      customCss: ['./src/styles/custom.css'],
      components: {
        SiteTitle: './src/components/SiteTitle.astro',
        Header: './src/components/Header.astro',
      },
      social: [
        {
          icon: 'github',
          label: 'GitHub',
          href: 'https://github.com/c5inco/torph-compose',
        },
      ],
      sidebar: [
        {
          label: 'Getting Started',
          items: [
            { label: 'Install', slug: 'getting-started/install' },
            { label: 'Quick Start', slug: 'getting-started/quick-start' },
          ],
        },
        {
          label: 'Guides',
          items: [
            { label: 'Smooth Auto-Sizing', slug: 'guides/auto-sizing' },
            { label: 'Easing, Springs & Clipping', slug: 'guides/easing-and-springs' },
            { label: 'Custom Plugins', slug: 'guides/custom-plugins' },
            { label: 'Accessibility & Containers', slug: 'guides/accessibility-and-containers' },
            { label: 'Coming from Web Torph', slug: 'guides/coming-from-torph' },
          ],
        },
        {
          label: 'Plugins & Reference',
          items: [
            { label: 'Plugin Catalogue (32)', slug: 'plugins' },
            { label: 'API Reference', slug: 'reference/api' },
            { label: 'Interactive Gallery', link: '/gallery/' },
            { label: 'Interactive Playground', link: '/playground/' },
          ],
        },
        {
          label: 'Internals',
          collapsed: true,
          items: [
            { label: 'Rendering Internals', slug: 'internals/rendering' },
            { label: 'Benchmarks & Performance', slug: 'internals/benchmarks' },
            { label: 'Regression Testing', slug: 'internals/regression-testing' },
            { label: 'Typography Reference', slug: 'internals/typography-reference' },
            { label: 'Implementation Status', slug: 'internals/status' },
          ],
        },
        {
          label: 'Releases & AI',
          items: [
            { label: 'Changelog', slug: 'changelog' },
            { label: 'Migration & Breaking Changes', slug: 'migration' },
            { label: 'AI Agent Skill', slug: 'ai-skill' },
          ],
        },
      ],
    }),
  ],
});
