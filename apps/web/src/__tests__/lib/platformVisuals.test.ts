import { IconCode, IconCoffee } from '@tabler/icons-react';
import { describe, expect, it } from 'vitest';

import { platformVisuals } from '../../lib/platformVisuals';

describe('platformVisuals', () => {
  it.each(['java-spring', 'java-micronaut'])('shows the Java icon and colour for %s', (slug) => {
    expect(platformVisuals(slug)).toEqual({ Icon: IconCoffee, color: 'orange' });
  });

  it('falls back to the neutral icon for an unknown platform', () => {
    expect(platformVisuals('unknown-platform')).toEqual({ Icon: IconCode, color: 'gray' });
  });
});
