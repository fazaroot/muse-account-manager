/** @type {import('tailwindcss').Config} */
export default {
  darkMode: 'class',
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        ink: '#20283A',
        primary: '#526FE5',
        primary2: '#7187ED',
        appbg: '#F4F6FB',
        darkbg: '#101522',
        darksurface: '#1A2233',
      },
      boxShadow: {
        soft: '0 12px 32px rgba(32, 40, 58, 0.08)',
      },
    },
  },
  plugins: [],
};
