-- The reviews of the site (docs/reviews.html). Run it once in Supabase: SQL Editor -> New query -> Run.
-- The site's key is public, so what each visitor can do is decided here, not in the page:
--   anyone reads, and whoever signs in with GitHub writes, changes and deletes only their own review.
-- To hide a review: Table Editor -> reviews -> hidden = true. Its author cannot bring it back.

create table public.reviews (
  user_id    uuid primary key default auth.uid() references auth.users on delete cascade, -- One review per person
  author     text not null,
  rating     smallint not null check (rating between 1 and 5),
  body       text not null check (char_length(btrim(body, E' \t\r\n')) between 1 and 1000 and char_length(body) <= 1000),
  lang       text not null check (lang in ('en', 'es', 'pt', 'zh')),
  hidden     boolean not null default false,
  updated_at timestamptz not null default now()
);

-- The name and the date are set here: if the page sent them, anyone could sign as someone else.
create function public.sign_review() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  select identity_data ->> 'user_name' into new.author
    from auth.identities where user_id = new.user_id and provider = 'github';
  if new.author is null then
    raise exception 'Sign in with GitHub to write a review';
  end if;
  new.updated_at := now();
  return new;
end $$;
revoke execute on function public.sign_review() from public, anon, authenticated; -- Only the trigger runs it

create trigger sign_review before insert or update of rating, body on public.reviews
  for each row execute function public.sign_review();

-- Columns: "author", "hidden" and "updated_at" cannot be written from the site.
revoke all on public.reviews from anon, authenticated;
grant select (user_id, author, rating, body, lang, updated_at) on public.reviews to anon, authenticated;
grant insert (rating, body, lang), update (rating, body, lang), delete on public.reviews to authenticated;

-- Rows
alter table public.reviews enable row level security;
create policy "Anyone reads the visible ones" on public.reviews for select using (not hidden);
create policy "Write your own" on public.reviews for insert to authenticated with check (user_id = (select auth.uid()));
create policy "Change your own" on public.reviews for update to authenticated
  using (user_id = (select auth.uid()) and not hidden) with check (user_id = (select auth.uid()));
create policy "Delete your own" on public.reviews for delete to authenticated
  using (user_id = (select auth.uid()) and not hidden);
