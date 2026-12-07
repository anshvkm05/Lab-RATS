const jwt = require('jsonwebtoken');
const crypto = require('crypto');

// Ephemeral per-boot secrets if env vars are not configured
const ACCESS_SECRET = process.env.ACCESS_SECRET || crypto.randomBytes(32).toString('hex');
const REFRESH_SECRET = process.env.REFRESH_SECRET || crypto.randomBytes(32).toString('hex');
const IS_PROD = process.env.NODE_ENV === 'production';

// Helper to extract cookie from raw Cookie header if req.cookies is unparsed
function getCookieFromHeader(cookieHeader, name) {
  if (!cookieHeader) return null;
  const matches = cookieHeader.match(new RegExp('(?:^|; )' + name.replace(/([\.$?*|{}\(\)\[\]\\\/\+^])/g, '\\$1') + '=([^;]*)'));
  return matches ? decodeURIComponent(matches[1]) : null;
}

// Generates tokens and attaches them as strict HttpOnly cookies
function issueRotatedCookies(res, userId, tokenFamilyId) {
  const jti = crypto.randomUUID(); // Unique ID for this specific refresh token

  const accessToken = jwt.sign({ userId }, ACCESS_SECRET, { expiresIn: '1h' });
  const refreshToken = jwt.sign(
    { userId, jti, familyId: tokenFamilyId },
    REFRESH_SECRET,
    { expiresIn: '7d' }
  );

  const baseCookieOptions = {
    httpOnly: true,
    secure: IS_PROD, // Render provides free HTTPS automatically in production
    sameSite: 'Lax'
  };

  res.cookie('access_token', accessToken, {
    ...baseCookieOptions,
    maxAge: 60 * 60 * 1000 // 1 hour
  });

  res.cookie('refresh_token', refreshToken, {
    ...baseCookieOptions,
    path: '/api/auth/rotate', // Restricts cookie so it's ONLY sent to the rotation endpoint
    maxAge: 7 * 24 * 60 * 60 * 1000 // 7 days
  });

  return { jti, expiresAt: new Date(Date.now() + 7 * 24 * 60 * 60 * 1000) };
}

// Middleware to protect your private API routes
function requireAuth(req, res, next) {
  const token = req.cookies?.access_token || getCookieFromHeader(req.headers?.cookie, 'access_token');
  if (!token) return res.status(401).json({ error: 'Unauthorized: No access token' });

  jwt.verify(token, ACCESS_SECRET, (err, decoded) => {
    if (err) return res.status(401).json({ error: 'Unauthorized: Token expired or invalid' });
    req.user = decoded;
    next();
  });
}

module.exports = { issueRotatedCookies, requireAuth, ACCESS_SECRET, REFRESH_SECRET };
