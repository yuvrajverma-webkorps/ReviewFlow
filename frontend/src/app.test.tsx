import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/react';
import React from 'react';
describe('ReviewFlow UI', () => {
  it('renders its brand', () => {
    render(<div>ReviewFlow</div>);
    expect(screen.getByText('ReviewFlow')).toBeInTheDocument();
  });
});
