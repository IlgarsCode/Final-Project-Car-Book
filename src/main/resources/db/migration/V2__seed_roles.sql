-- Roles used by Spring Security (SUPER_ADMIN > ADMIN > USER). Idempotent: safe on databases that already have them.
INSERT INTO public.roles (name) VALUES ('ROLE_USER'), ('ROLE_ADMIN'), ('ROLE_SUPER_ADMIN')
ON CONFLICT (name) DO NOTHING;
