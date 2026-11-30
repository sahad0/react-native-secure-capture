jest.mock('../NativeSecureCapture', () => ({
  __esModule: true,
  default: null,
}));

import { listSecure } from '../index';

it('explains what to do when the native module is missing', async () => {
  await expect(listSecure()).rejects.toMatchObject({
    code: 'E_NOT_LINKED',
    message: expect.stringContaining('pod install'),
  });
});
