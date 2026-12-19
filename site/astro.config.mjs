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
          label: 'Explore',
          items: [
            { label: 'Interactive Gallery (32 demos)', link: '/gallery/' },
            {
              label: 'GitHub Repository',
              link: 'https://github.com/c5inco/torph-compose',
              attrs: { target: '_blank', rel: 'noopener noreferrer' },
            },
          ],
        },
      ],
    }),
  ],
});
